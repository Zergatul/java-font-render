package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Pair adjustments of the {@code kern} feature in {@code GPOS} for one script and language.
 *
 * <p>Lookups with pair adjustments (type 2) in both formats are used, including those in extension subtables (type 9).
 * Lookups of other types, such as contextual ones, are left out, while the remaining ones still apply.
 *
 * <p>The lookups that are used are checked in advance. If any part of them is malformed or unknown, reading fails
 * instead of returning a part of the kerning, because a missing subtable could expose values that it should hide.
 * Subtables can share data, so both their number and the amount of data to read are limited.
 */
final class GposKerning {

    private static final String FEATURE = "kern";

    private static final int PAIR_ADJUSTMENT = 2;
    private static final int EXTENSION = 9;

    /** Limits the work for each pair of glyphs. This also ensures that sums of 16-bit adjustments fit in an int. */
    static final int MAX_SUBTABLES = 1 << 12;

    /** Limit for all lookups together, where data that is used several times counts each time. */
    static final int MAX_BYTES = 1 << 24;

    private final List<Lookup> lookups; // in the order of application, each with at least one subtable

    private GposKerning(List<Lookup> lookups) {
        this.lookups = lookups;
    }

    /**
     * Reads the pair adjustments, or returns empty if the font has none for this script and language. See
     * {@link LayoutTable#languageSystem} for how these are selected.
     *
     * @param gdef classes of the glyphs. Without them, lookups do not skip any glyphs.
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GposKerning> read(LayoutTable gpos, Optional<GdefTable> gdef, String script, String language)
            throws FontFormatException {
        Budget budget = new Budget();
        List<Lookup> lookups = new ArrayList<>();
        for (int index : gpos.lookupIndexes(script, language, FEATURE).stream().toArray()) {
            LayoutTable.Lookup lookup = gpos.lookup(index);
            budget.useBytes(6 + 2L * lookup.subtableCount() + (lookup.markFilteringSet().isPresent() ? 2 : 0));
            List<IndexedSubtable> subtables = readSubtables(lookup, budget);
            if (!subtables.isEmpty()) {
                lookups.add(new Lookup(
                        index, lookup.type() == EXTENSION, GlyphFilter.create(lookup, gdef, budget), subtables));
            }
        }
        return lookups.isEmpty() ? Optional.empty() : Optional.of(new GposKerning(lookups));
    }

    /** Returns the subtables that can match any pair, or an empty list if the type is not supported. */
    private static List<IndexedSubtable> readSubtables(LayoutTable.Lookup lookup, Budget budget)
            throws FontFormatException {
        if (lookup.type() != PAIR_ADJUSTMENT && lookup.type() != EXTENSION) {
            return List.of();
        }
        List<IndexedSubtable> subtables = new ArrayList<>();
        for (int i = 0; i < lookup.subtableCount(); i++) {
            budget.useSubtable();
            FontReader reader = lookup.subtable(i);
            if (lookup.type() == EXTENSION) {
                int format = reader.readUInt16();
                if (format != 1) {
                    throw reader.error(0, "unsupported extension format " + format);
                }
                int type = reader.readUInt16(); // supposed to be the same for all subtables of a lookup
                if (type != PAIR_ADJUSTMENT) {
                    if (i == 0) {
                        return List.of();
                    }
                    throw reader.error(2, "type " + type + " differs from the other subtables of the lookup");
                }
                long offset = reader.readUInt32();
                budget.useBytes(reader.position());
                reader = LayoutTable.open(reader, offset, reader.position(), "extension subtable " + i);
            }
            Subtable subtable = Subtable.read(reader, budget);
            if (!subtable.isEmpty()) {
                subtables.add(new IndexedSubtable(i, subtable));
            }
        }
        return subtables;
    }

    /** Returns the adjustments without explaining them, see {@link #adjustments(int[], Consumer)}. */
    ValueRecord[] adjustments(int[] glyphIds) throws FontFormatException {
        return adjustments(glyphIds, _ -> {});
    }

    /**
     * Returns the sum of the adjustments from all lookups for each glyph of a line. The glyphs are listed from left to
     * right.
     *
     * @param trace receives every pair that a lookup matches, in the order of application, even if its values are zero
     */
    ValueRecord[] adjustments(int[] glyphIds, Consumer<PairAdjustment> trace) throws FontFormatException {
        ValueRecord[] totals = new ValueRecord[glyphIds.length];
        Arrays.fill(totals, ValueRecord.ZERO);
        for (Lookup lookup : lookups) {
            lookup.apply(glyphIds, totals, trace);
        }
        return totals;
    }

    private static final class Budget {

        private long bytes = MAX_BYTES;
        private int subtables = MAX_SUBTABLES;

        void useBytes(long count) throws FontFormatException {
            bytes -= count;
            if (bytes < 0) {
                throw new FontFormatException("kern feature has more than " + MAX_BYTES + " bytes of lookups");
            }
        }

        void useSubtable() throws FontFormatException {
            if (--subtables < 0) {
                throw new FontFormatException("kern feature has more than " + MAX_SUBTABLES + " subtables");
            }
        }

        CoverageTable readCoverage(FontReader reader) throws FontFormatException {
            CoverageTable coverage = CoverageTable.read(reader);
            useBytes(reader.position());
            return coverage;
        }

        ClassDefTable readClasses(FontReader reader) throws FontFormatException {
            ClassDefTable classes = ClassDefTable.read(reader);
            useBytes(reader.position());
            return classes;
        }
    }

    /** Subtable with its index in the lookup, where empty ones are left out. */
    private record IndexedSubtable(int index, Subtable subtable) {}

    private record Lookup(int index, boolean isExtension, GlyphFilter filter, List<IndexedSubtable> subtables) {

        void apply(int[] glyphIds, ValueRecord[] totals, Consumer<PairAdjustment> trace) throws FontFormatException {
            int left = -1;
            for (int right = 0; right < glyphIds.length; right++) {
                if (filter.skips(glyphIds[right])) {
                    continue;
                }
                if (left < 0) {
                    left = right;
                    continue;
                }
                Optional<PairAdjustment> found = find(glyphIds, left, right);
                if (found.isPresent()) {
                    PairAdjustment pair = found.get();
                    trace.accept(pair);
                    totals[left] = totals[left].plus(pair.leftValue());
                    if (pair.rightValue().isPresent()) {
                        totals[right] = totals[right].plus(pair.rightValue().get());
                        left = -1; // The right glyph cannot start another pair.
                        continue;
                    }
                }
                left = right;
            }
        }

        /** Returns the values from the first subtable that has the pair, even if they are all zero. */
        private Optional<PairAdjustment> find(int[] glyphIds, int left, int right) throws FontFormatException {
            for (IndexedSubtable indexed : subtables) {
                Optional<PairValues> found = indexed.subtable().find(glyphIds[left], glyphIds[right]);
                if (found.isPresent()) {
                    PairValues values = found.get();
                    return Optional.of(new PairAdjustment(left, right, values.left(), values.right(),
                            new PairAdjustment.GposSource(index, indexed.index(), isExtension, values.classes())));
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Decides which glyphs a lookup skips, as if they were not in the text.
     *
     * @param flags   see {@link LayoutTable.Lookup#flags()}
     * @param gdef    empty if no glyphs are skipped
     * @param markSet the only marks that are not skipped, if there is such a set
     */
    private record GlyphFilter(
            int flags, int markAttachmentClass, Optional<GdefTable> gdef, Optional<CoverageTable> markSet) {

        static GlyphFilter create(LayoutTable.Lookup lookup, Optional<GdefTable> gdef, Budget budget)
                throws FontFormatException {
            boolean ignoreMarks = (lookup.flags() & LayoutTable.Lookup.IGNORE_MARKS) != 0;
            Optional<CoverageTable> markSet = !ignoreMarks && gdef.isPresent() && lookup.markFilteringSet().isPresent()
                    ? Optional.of(budget.readCoverage(
                            gdef.get().markGlyphSet(lookup.markFilteringSet().getAsInt())))
                    : Optional.empty();
            return new GlyphFilter(lookup.flags(), lookup.markAttachmentClass(), gdef, markSet);
        }

        boolean skips(int glyphId) {
            if (gdef.isEmpty()) {
                return false;
            }
            return switch (gdef.get().classOf(glyphId)) {
                case GdefTable.BASE -> (flags & LayoutTable.Lookup.IGNORE_BASE_GLYPHS) != 0;
                case GdefTable.LIGATURE -> (flags & LayoutTable.Lookup.IGNORE_LIGATURES) != 0;
                case GdefTable.MARK -> skipsMark(glyphId);
                default -> false;
            };
        }

        private boolean skipsMark(int glyphId) {
            if ((flags & LayoutTable.Lookup.IGNORE_MARKS) != 0) {
                return true;
            }
            if (markSet.isPresent()) { // takes precedence over the attachment class
                return markSet.get().index(glyphId) == CoverageTable.NOT_COVERED;
            }
            return markAttachmentClass != 0 && gdef.get().markAttachmentClassOf(glyphId) != markAttachmentClass;
        }
    }

    /**
     * Adjustments of both glyphs of a pair.
     *
     * @param right   only present if the subtable has values for the right glyph
     * @param classes only present if the values belong to classes of glyphs
     */
    private record PairValues(
            ValueRecord left, Optional<ValueRecord> right, Optional<PairAdjustment.ClassPair> classes) {

        static int size(int leftFormat, int rightFormat) {
            return ValueRecord.size(leftFormat) + ValueRecord.size(rightFormat);
        }

        static PairValues read(
                FontReader reader, int leftFormat, int rightFormat, Optional<PairAdjustment.ClassPair> classes)
                throws FontFormatException {
            ValueRecord left = ValueRecord.read(reader, leftFormat);
            Optional<ValueRecord> right = rightFormat == 0
                    ? Optional.empty()
                    : Optional.of(ValueRecord.read(reader, rightFormat));
            return new PairValues(left, right, classes);
        }
    }

    private sealed interface Subtable {

        static Subtable read(FontReader table, Budget budget) throws FontFormatException {
            int format = table.readUInt16();
            return switch (format) {
                case 1 -> GlyphPairs.read(table, budget);
                case 2 -> ClassPairs.read(table, budget);
                default -> throw table.error(0, "unsupported pair adjustment format " + format);
            };
        }

        /** Tells whether the subtable cannot match any pair. */
        boolean isEmpty();

        /** Returns the values of a pair, or empty if the next subtable should be tried. */
        Optional<PairValues> find(int left, int right) throws FontFormatException;
    }

    /**
     * Format 1: lists of right glyphs, one for each left glyph.
     *
     * @param sets indexed by the coverage index of the left glyph
     */
    private record GlyphPairs(CoverageTable coverage, int leftFormat, int rightFormat, PairSet[] sets)
            implements Subtable {

        static GlyphPairs read(FontReader table, Budget budget) throws FontFormatException {
            int coverageOffset = table.readUInt16();
            int leftFormat = table.readUInt16();
            int rightFormat = table.readUInt16();
            int count = table.readUInt16();
            FontReader offsets = table.readSlice(count * 2L, "pair set offsets");
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            if (coverage.size() > count) {
                throw table.error(coverage.size() + " glyphs are covered, but there are only " + count + " pair sets");
            }
            Map<Integer, PairSet> setsByOffset = new HashMap<>(); // often shared
            PairSet[] sets = new PairSet[coverage.size()];
            for (int i = 0; i < sets.length; i++) {
                int offset = offsets.readUInt16();
                PairSet set = setsByOffset.get(offset);
                if (set == null) {
                    set = PairSet.read(LayoutTable.open(table, offset, table.position(), "pair set " + i),
                            PairValues.size(leftFormat, rightFormat), budget);
                    setsByOffset.put(offset, set);
                }
                sets[i] = set;
            }
            return new GlyphPairs(coverage, leftFormat, rightFormat, sets);
        }

        @Override
        public boolean isEmpty() {
            return Arrays.stream(sets).allMatch(set -> set.rightGlyphs.length == 0);
        }

        @Override
        public Optional<PairValues> find(int left, int right) throws FontFormatException {
            int index = coverage.index(left);
            if (index == CoverageTable.NOT_COVERED) {
                return Optional.empty();
            }
            PairSet set = sets[index];
            int pair = Arrays.binarySearch(set.rightGlyphs, (char) right);
            return pair < 0
                    ? Optional.empty()
                    : Optional.of(PairValues.read(set.values(pair), leftFormat, rightFormat, Optional.empty()));
        }
    }

    /**
     * Right glyphs in ascending order.
     *
     * @param records right glyph and values of each pair
     */
    private record PairSet(char[] rightGlyphs, FontReader records, int recordSize) {

        static PairSet read(FontReader table, int valueSize, Budget budget) throws FontFormatException {
            int count = table.readUInt16();
            int recordSize = 2 + valueSize;
            FontReader records = table.readSlice((long) count * recordSize, "pairs");
            budget.useBytes(table.position());
            char[] rightGlyphs = new char[count];
            for (int i = 0; i < count; i++) {
                rightGlyphs[i] = (char) records.readUInt16();
                if (i > 0 && rightGlyphs[i] <= rightGlyphs[i - 1]) {
                    throw records.error(i * recordSize, "right glyph " + (int) rightGlyphs[i]
                            + " is not greater than the previous one " + (int) rightGlyphs[i - 1]);
                }
                records.skip(valueSize);
            }
            return new PairSet(rightGlyphs, records, recordSize);
        }

        FontReader values(int index) throws FontFormatException {
            return records.slice((long) index * recordSize + 2, recordSize - 2, "pair values");
        }
    }

    /**
     * Format 2: a matrix with values for each class of left glyphs and each class of right ones. It has every pair
     * whose left glyph is covered, including those with class 0, unless a class is outside of the matrix.
     */
    private record ClassPairs(
            CoverageTable coverage, int leftFormat, int rightFormat, ClassDefTable leftClasses,
            ClassDefTable rightClasses, int leftCount, int rightCount, FontReader matrix) implements Subtable {

        static ClassPairs read(FontReader table, Budget budget) throws FontFormatException {
            int coverageOffset = table.readUInt16();
            int leftFormat = table.readUInt16();
            int rightFormat = table.readUInt16();
            int leftClassesOffset = table.readUInt16();
            int rightClassesOffset = table.readUInt16();
            int leftCount = table.readUInt16();
            int rightCount = table.readUInt16();
            // The matrix is only checked for its size, which can exceed the range of an int.
            FontReader matrix = table.readSlice(
                    (long) leftCount * rightCount * PairValues.size(leftFormat, rightFormat), "class pairs");
            int headerSize = table.position();
            budget.useBytes(headerSize);
            return new ClassPairs(
                    budget.readCoverage(LayoutTable.open(table, coverageOffset, headerSize, "coverage")),
                    leftFormat, rightFormat,
                    budget.readClasses(LayoutTable.open(table, leftClassesOffset, headerSize, "left classes")),
                    budget.readClasses(LayoutTable.open(table, rightClassesOffset, headerSize, "right classes")),
                    leftCount, rightCount, matrix);
        }

        @Override
        public boolean isEmpty() {
            return coverage.size() == 0 || leftCount == 0 || rightCount == 0;
        }

        @Override
        public Optional<PairValues> find(int left, int right) throws FontFormatException {
            if (coverage.index(left) == CoverageTable.NOT_COVERED) {
                return Optional.empty();
            }
            int leftClass = leftClasses.classOf(left);
            int rightClass = rightClasses.classOf(right);
            if (leftClass >= leftCount || rightClass >= rightCount) {
                return Optional.empty();
            }
            int size = PairValues.size(leftFormat, rightFormat);
            long offset = ((long) leftClass * rightCount + rightClass) * size;
            return Optional.of(PairValues.read(matrix.slice(offset, size, "pair values"), leftFormat, rightFormat,
                    Optional.of(new PairAdjustment.ClassPair(leftClass, rightClass))));
        }
    }
}

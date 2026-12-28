package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Lookups in {@code GPOS} for one script and language: those of the {@code kern} feature, those that belong to the
 * selected {@link Substitutions}, or both. The latter move the glyphs that a feature substitutes, or adjust glyphs on
 * their own. They do not depend on the kerning, and their values are kept apart from it.
 *
 * <p>Lookups with single adjustments (type 1) and pair adjustments (type 2) in both formats are used, including those
 * in extension subtables (type 9). Lookups of other types, such as contextual ones, are left out, while the remaining
 * ones still apply.
 *
 * <p>The lookups that are used are checked in advance. If any part of them is malformed or unknown, reading fails
 * instead of returning a part of the adjustments, because a missing subtable could expose values that it should hide.
 * The kerning and the other features are read separately, so neither makes the other one fail. Subtables can share
 * data, so both their number and the amount of data to read are limited.
 */
final class GposPositioning {

    private static final String KERNING = "kern";

    private static final int SINGLE_ADJUSTMENT = 1;
    private static final int PAIR_ADJUSTMENT = 2;
    private static final int EXTENSION = 9;

    /**
     * Limits the work for each glyph or pair of glyphs. This also ensures that sums of 16-bit adjustments fit in an
     * int. Like {@link #MAX_BYTES}, it applies to the kerning and to the other features separately.
     */
    static final int MAX_SUBTABLES = 1 << 12;

    /** Limit for all lookups together, where data that is used several times counts each time. */
    static final int MAX_BYTES = 1 << 24;

    private final SortedMap<Integer, Lookup> lookups; // by index, which is the order of application
    private final BitSet kerning; // indexes of those that belong to the kerning, even if other features share them
    private final Map<String, BitSet> features; // indexes of the lookups of each selected feature that has any

    private GposPositioning(SortedMap<Integer, Lookup> lookups, BitSet kerning, Map<String, BitSet> features) {
        this.lookups = lookups;
        this.kerning = kerning;
        this.features = features;
    }

    /**
     * Reads the {@code kern} feature, or returns empty if the font has nothing supported there for this script and
     * language. See {@link LayoutTable#languageSystem} for how these are selected.
     *
     * @param gdef classes of the glyphs. Without them, lookups do not skip any glyphs.
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GposPositioning> readKerning(
            LayoutTable gpos, Optional<GdefTable> gdef, String script, String language) throws FontFormatException {
        SortedMap<Integer, Lookup> lookups = readLookups(gpos, gdef, gpos.lookupIndexes(script, language, KERNING),
                new LayoutBudget("kern feature", MAX_SUBTABLES, MAX_BYTES));
        BitSet kerning = new BitSet();
        lookups.keySet().forEach(kerning::set);
        return lookups.isEmpty() ? Optional.empty() : Optional.of(new GposPositioning(lookups, kerning, Map.of()));
    }

    /**
     * Reads the features of the same tags that are selected in {@code GSUB}, see {@link GsubSubstitution#read}. The
     * result does not depend on whether the font has any substitutions for them.
     *
     * <p>If the language system requires the {@code kern} feature, it is still left out here. It only applies if
     * kerning is requested, since it could otherwise be added to that of the {@code kern} table.
     *
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GposPositioning> readFeatures(
            LayoutTable gpos, Optional<GdefTable> gdef, String script, String language, Substitutions requested)
            throws FontFormatException {
        if (requested.equals(Substitutions.NONE)) {
            LayoutTable.parseTag(script);
            LayoutTable.parseTag(language);
            return Optional.empty();
        }
        Optional<LayoutTable.LanguageSystem> system = gpos.languageSystem(script, language);
        if (system.isEmpty()) {
            return Optional.empty();
        }
        BitSet indexes = system.get().isRequired(KERNING) ? new BitSet() : system.get().requiredLookupIndexes();
        Map<String, BitSet> features = requested.addLookups(system.get(), indexes);
        SortedMap<Integer, Lookup> lookups = readLookups(
                gpos, gdef, indexes, new LayoutBudget("GPOS selection", MAX_SUBTABLES, MAX_BYTES));
        features.values().removeIf(lookupsOfFeature -> lookupsOfFeature.stream().noneMatch(lookups::containsKey));
        return lookups.isEmpty()
                ? Optional.empty()
                : Optional.of(new GposPositioning(lookups, new BitSet(), features));
    }

    /** Combines the kerning with other features. A lookup in both applies once and counts as kerning. */
    static Optional<GposPositioning> combine(
            Optional<GposPositioning> kerning, Optional<GposPositioning> features) {
        if (kerning.isEmpty() || features.isEmpty()) {
            return kerning.or(() -> features);
        }
        SortedMap<Integer, Lookup> lookups = new TreeMap<>(features.get().lookups);
        lookups.putAll(kerning.get().lookups);
        return Optional.of(new GposPositioning(lookups, kerning.get().kerning, features.get().features));
    }

    /** Returns the supported lookups that can match any glyph. */
    private static SortedMap<Integer, Lookup> readLookups(
            LayoutTable gpos, Optional<GdefTable> gdef, BitSet indexes, LayoutBudget budget)
            throws FontFormatException {
        SortedMap<Integer, Lookup> lookups = new TreeMap<>();
        for (int index : indexes.stream().toArray()) {
            LayoutTable.Lookup lookup = gpos.lookup(index);
            budget.useHeader(lookup);
            Optional<LookupSubtables> opened = LookupSubtables.open(
                    lookup, EXTENSION, type -> type == SINGLE_ADJUSTMENT || type == PAIR_ADJUSTMENT, budget);
            if (opened.isEmpty()) {
                continue;
            }
            if (opened.get().type() == SINGLE_ADJUSTMENT) {
                List<SingleAdjustment> subtables = new ArrayList<>();
                for (FontReader reader : opened.get().readers()) {
                    SingleAdjustment subtable = SingleAdjustment.read(reader, budget);
                    if (subtable.coverage.size() > 0) {
                        subtables.add(subtable);
                    }
                }
                if (!subtables.isEmpty()) {
                    lookups.put(index, new SingleLookup(GlyphFilter.create(lookup, gdef, budget), subtables));
                }
            } else {
                List<IndexedSubtable> subtables = readPairSubtables(opened.get().readers(), budget);
                if (!subtables.isEmpty()) {
                    lookups.put(index, new PairLookup(
                            index, lookup.type() == EXTENSION, GlyphFilter.create(lookup, gdef, budget), subtables));
                }
            }
        }
        return lookups;
    }

    /** Returns the subtables that can match any pair. */
    private static List<IndexedSubtable> readPairSubtables(List<FontReader> readers, LayoutBudget budget)
            throws FontFormatException {
        List<IndexedSubtable> subtables = new ArrayList<>();
        for (int i = 0; i < readers.size(); i++) {
            PairSubtable subtable = PairSubtable.read(readers.get(i), budget);
            if (!subtable.isEmpty()) {
                subtables.add(new IndexedSubtable(i, subtable));
            }
        }
        return subtables;
    }

    /**
     * Returns the tags of the selected features that have any supported lookup, see {@link Substitutions#features()}.
     * This does not tell which glyphs they affect. The kerning is not one of them.
     */
    Set<String> features() {
        return Set.copyOf(features.keySet());
    }

    /**
     * Sums of the values from all lookups for each glyph of a run.
     *
     * @param kerning           values from the {@code kern} feature
     * @param positioning       values from the other features
     * @param effectiveFeatures those of the {@link #features()} with a lookup that has a value other than zero for any
     *                          glyph. If several features share the lookup, all of them count, also with the kerning.
     */
    record Adjustments(ValueRecord[] kerning, ValueRecord[] positioning, Set<String> effectiveFeatures) {

        /** Creates the result for a number of glyphs that nothing adjusts. */
        static Adjustments none(int count) {
            return new Adjustments(zeros(count), zeros(count), Set.of());
        }

        private static ValueRecord[] zeros(int count) {
            ValueRecord[] values = new ValueRecord[count];
            Arrays.fill(values, ValueRecord.ZERO);
            return values;
        }
    }

    /** Returns the adjustments without explaining them, see {@link #adjustments(int[], Consumer)}. */
    Adjustments adjustments(int[] glyphIds) throws FontFormatException {
        return adjustments(glyphIds, _ -> {});
    }

    /**
     * Applies all lookups to the glyphs of a run, which are listed from left to right after any substitutions.
     *
     * @param trace receives every pair that a lookup of the kerning matches, in the order of application, even if its
     *              values are zero. Single adjustments and other features are not reported.
     */
    Adjustments adjustments(int[] glyphIds, Consumer<PairAdjustment> trace) throws FontFormatException {
        ValueRecord[] kerningTotals = Adjustments.zeros(glyphIds.length);
        ValueRecord[] positioningTotals = Adjustments.zeros(glyphIds.length);
        BitSet effective = new BitSet();
        for (var entry : lookups.entrySet()) {
            int index = entry.getKey();
            boolean isKerning = kerning.get(index);
            effective.set(index, entry.getValue().apply(
                    glyphIds, isKerning ? kerningTotals : positioningTotals, isKerning ? trace : _ -> {}));
        }
        Set<String> effectiveFeatures = new HashSet<>();
        features.forEach((feature, indexes) -> {
            if (indexes.intersects(effective)) {
                effectiveFeatures.add(feature);
            }
        });
        return new Adjustments(kerningTotals, positioningTotals, Set.copyOf(effectiveFeatures));
    }

    private sealed interface Lookup {

        /**
         * Goes over the run once and adds the values to the totals.
         *
         * @param trace receives the pairs, if there are any
         * @return whether any value is not zero
         */
        boolean apply(int[] glyphIds, ValueRecord[] totals, Consumer<PairAdjustment> trace) throws FontFormatException;
    }

    private record SingleLookup(GlyphFilter filter, List<SingleAdjustment> subtables) implements Lookup {

        @Override
        public boolean apply(int[] glyphIds, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            boolean isEffective = false;
            for (int i = 0; i < glyphIds.length; i++) {
                if (filter.skips(glyphIds[i])) {
                    continue;
                }
                for (SingleAdjustment subtable : subtables) {
                    Optional<ValueRecord> value = subtable.find(glyphIds[i]);
                    if (value.isPresent()) { // hides the later subtables, even if it is zero
                        totals[i] = totals[i].plus(value.get());
                        isEffective |= !value.get().equals(ValueRecord.ZERO);
                        break;
                    }
                }
            }
            return isEffective;
        }
    }

    /**
     * Adjustments of single glyphs. Format 1 has the same value for all covered glyphs, and format 2 one for each.
     *
     * @param values one or several records of the same format
     */
    private record SingleAdjustment(CoverageTable coverage, int valueFormat, boolean isShared, FontReader values) {

        static SingleAdjustment read(FontReader table, LayoutBudget budget) throws FontFormatException {
            int format = table.readUInt16();
            if (format != 1 && format != 2) {
                throw table.error(0, "unsupported single adjustment format " + format);
            }
            int coverageOffset = table.readUInt16();
            int valueFormat = table.readUInt16();
            boolean isShared = format == 1;
            int count = isShared ? 1 : table.readUInt16();
            FontReader values = table.readSlice((long) count * ValueRecord.size(valueFormat), "single values");
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            if (!isShared && coverage.size() > count) {
                throw table.error(coverage.size() + " glyphs are covered, but there are only " + count + " values");
            }
            return new SingleAdjustment(coverage, valueFormat, isShared, values);
        }

        /** Returns the value of a glyph, or empty if the next subtable should be tried. */
        Optional<ValueRecord> find(int glyphId) throws FontFormatException {
            int index = coverage.index(glyphId);
            if (index == CoverageTable.NOT_COVERED) {
                return Optional.empty();
            }
            int size = ValueRecord.size(valueFormat);
            return Optional.of(ValueRecord.read(
                    values.slice(isShared ? 0 : (long) index * size, size, "single value"), valueFormat));
        }
    }

    /** Subtable with its index in the lookup, where empty ones are left out. */
    private record IndexedSubtable(int index, PairSubtable subtable) {}

    private record PairLookup(int index, boolean isExtension, GlyphFilter filter, List<IndexedSubtable> subtables)
            implements Lookup {

        @Override
        public boolean apply(int[] glyphIds, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            boolean isEffective = false;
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
                    isEffective |= !pair.leftValue().equals(ValueRecord.ZERO)
                            || !pair.rightValue().orElse(ValueRecord.ZERO).equals(ValueRecord.ZERO);
                    if (pair.rightValue().isPresent()) {
                        totals[right] = totals[right].plus(pair.rightValue().get());
                        left = -1; // The right glyph cannot start another pair.
                        continue;
                    }
                }
                left = right;
            }
            return isEffective;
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

    private sealed interface PairSubtable {

        static PairSubtable read(FontReader table, LayoutBudget budget) throws FontFormatException {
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
            implements PairSubtable {

        static GlyphPairs read(FontReader table, LayoutBudget budget) throws FontFormatException {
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

        static PairSet read(FontReader table, int valueSize, LayoutBudget budget) throws FontFormatException {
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
            ClassDefTable rightClasses, int leftCount, int rightCount, FontReader matrix) implements PairSubtable {

        static ClassPairs read(FontReader table, LayoutBudget budget) throws FontFormatException {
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

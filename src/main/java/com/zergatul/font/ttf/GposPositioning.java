package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * Lookups in {@code GPOS} for one script and language: those of the {@code kern} feature, those that belong to the
 * selected {@link Substitutions}, those of the {@code mark} and {@code mkmk} features, or any combination. The selected
 * features move the glyphs that they substitute, or adjust glyphs on their own. They do not depend on the kerning, and
 * their values are kept apart from it.
 *
 * <p>Lookups with single adjustments (type 1) and pair adjustments (type 2) in both formats are used, including those
 * in extension subtables (type 9). The {@code mark} feature also uses attachments of marks to base glyphs (type 4) and
 * to components of ligatures (type 5), and the {@code mkmk} feature those of marks to other marks (type 6). Lookups of
 * other types, such as contextual ones, are left out, while the remaining ones still apply.
 *
 * <p>The lookups that are used are checked in advance. If any part of them is malformed or unknown, reading fails
 * instead of returning a part of the adjustments, because a missing subtable could expose values that it should hide.
 * The kerning, each kind of attachments and the other features are read separately, so none makes another one fail.
 * Subtables can share data, so both their number and the amount of data to read are limited.
 *
 * <p>The values are those of the default instance of a variable font, unless {@link #at} selects another position. This
 * neither changes which lookups there are, nor which glyphs they match.
 *
 * <p>Applying the lookups does not change them, and values are read with a new cursor each time. The result can thus be
 * used for any number of runs. It refers to the data of the font.
 */
final class GposPositioning {

    private static final String KERNING = "kern";
    private static final String MARKS = "mark";
    private static final String STACKED_MARKS = "mkmk";

    private static final int SINGLE_ADJUSTMENT = 1;
    private static final int PAIR_ADJUSTMENT = 2;
    private static final int MARK_TO_BASE = 4;
    private static final int MARK_TO_LIGATURE = 5;
    private static final int MARK_TO_MARK = 6;
    private static final int EXTENSION = 9;

    /**
     * Limits the work for each glyph or pair of glyphs. This also ensures that sums of 16-bit adjustments fit in an
     * int. Like {@link #MAX_BYTES}, it applies to the kerning, to each of both features for marks, to the ligatures in
     * each of these and to the other features separately.
     */
    static final int MAX_SUBTABLES = 1 << 12;

    /** Limit for all lookups together, where data that is used several times counts each time. */
    static final int MAX_BYTES = 1 << 24;

    private final SortedMap<Integer, Lookup> lookups; // by index, which is the order of application
    private final BitSet kerning; // indexes of those that belong to the kerning, even if other features share them
    private final BitSet otherFeatures; // lookups that apply even when kerning is off
    private final Map<String, BitSet> features; // indexes of the lookups of each selected feature that has any
    private final Optional<IntPredicate> marks; // tells which glyphs are marks, only present if these are attached
    private final GposVariations variations;

    private GposPositioning(
            SortedMap<Integer, Lookup> lookups, BitSet kerning, BitSet otherFeatures, Map<String, BitSet> features,
            Optional<IntPredicate> marks) {
        this(lookups, kerning, otherFeatures, features, marks, GposVariations.NONE);
    }

    private GposPositioning(
            SortedMap<Integer, Lookup> lookups, BitSet kerning, BitSet otherFeatures, Map<String, BitSet> features,
            Optional<IntPredicate> marks, GposVariations variations) {
        this.lookups = lookups;
        this.kerning = kerning;
        this.otherFeatures = otherFeatures;
        this.features = features;
        this.marks = marks;
        this.variations = variations;
    }

    /**
     * Returns the same lookups with their values at another position in the design space. Nothing is read again.
     *
     * @param variations have to be from the same font
     */
    GposPositioning at(GposVariations variations) {
        return variations == this.variations ? this
                : new GposPositioning(lookups, kerning, otherFeatures, features, marks, variations);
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
                GposPositioning::isAdjustment, new LayoutBudget("kern feature", MAX_SUBTABLES, MAX_BYTES));
        return lookups.isEmpty()
                ? Optional.empty()
                : Optional.of(new GposPositioning(
                        lookups, indexes(lookups), new BitSet(), Map.of(), Optional.empty()));
    }

    private static BitSet indexes(SortedMap<Integer, Lookup> lookups) {
        BitSet indexes = new BitSet();
        lookups.keySet().forEach(indexes::set);
        return indexes;
    }

    /**
     * Reads the {@code mark} feature, or returns empty if it does not attach any marks to base glyphs for this script
     * and language. Adjustments in the same feature are included, but are not enough on their own.
     *
     * <p>The result treats all glyphs as marks that have this class in {@code GDEF}. If the font does not classify its
     * glyphs, these are the ones with an anchor for marks. The characters do not matter in either case.
     *
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GposPositioning> readMarks(
            LayoutTable gpos, Optional<GdefTable> gdef, String script, String language) throws FontFormatException {
        SortedMap<Integer, Lookup> lookups = readLookups(gpos, gdef, gpos.lookupIndexes(script, language, MARKS),
                type -> isAdjustment(type) || type == MARK_TO_BASE,
                new LayoutBudget("mark feature", MAX_SUBTABLES, MAX_BYTES));
        return lookups.values().stream().anyMatch(MarkToBaseLookup.class::isInstance)
                ? Optional.of(withMarks(lookups, gdef))
                : Optional.empty();
    }

    /**
     * Reads the attachments to ligatures in one of both features for marks, or returns empty if there are none for this
     * script and language. Adjustments in the same feature are included, but are not enough on their own. The other
     * methods leave these attachments out, so that malformed ones do not affect other marks.
     *
     * <p>Marks are the same glyphs as for {@link #readMarks}.
     *
     * @param isStacked whether to read the {@code mkmk} feature instead of {@code mark}
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GposPositioning> readLigatureMarks(
            LayoutTable gpos, Optional<GdefTable> gdef, String script, String language, boolean isStacked)
            throws FontFormatException {
        String feature = isStacked ? STACKED_MARKS : MARKS;
        SortedMap<Integer, Lookup> lookups = readLookups(gpos, gdef, gpos.lookupIndexes(script, language, feature),
                type -> isAdjustment(type) || type == MARK_TO_LIGATURE,
                new LayoutBudget(feature + " feature for ligatures", MAX_SUBTABLES, MAX_BYTES));
        return lookups.values().stream().anyMatch(MarkToLigatureLookup.class::isInstance)
                ? Optional.of(withMarks(lookups, gdef))
                : Optional.empty();
    }

    /**
     * Reads the {@code mkmk} feature, or returns empty if nothing attaches marks to other marks for this script and
     * language. Attachments to base glyphs and adjustments in the same feature are included, but are not enough on
     * their own. Attachments to other marks in the {@code mark} feature count as well, since {@link #readMarks} leaves
     * them out.
     *
     * <p>Marks are the same glyphs as for {@link #readMarks}. Without classes in {@code GDEF}, these are the ones with
     * an anchor for either side of an attachment to another mark. If both results are combined, the marks of either
     * one count.
     *
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GposPositioning> readStackedMarks(
            LayoutTable gpos, Optional<GdefTable> gdef, String script, String language) throws FontFormatException {
        LayoutBudget budget = new LayoutBudget("mkmk feature", MAX_SUBTABLES, MAX_BYTES);
        BitSet indexes = gpos.lookupIndexes(script, language, STACKED_MARKS);
        SortedMap<Integer, Lookup> lookups = readLookups(gpos, gdef, indexes,
                type -> isAdjustment(type) || type == MARK_TO_BASE || type == MARK_TO_MARK, budget);
        BitSet others = gpos.lookupIndexes(script, language, MARKS);
        others.andNot(indexes);
        lookups.putAll(readLookups(gpos, gdef, others, type -> type == MARK_TO_MARK, budget));
        return lookups.values().stream().anyMatch(MarkToMarkLookup.class::isInstance)
                ? Optional.of(withMarks(lookups, gdef))
                : Optional.empty();
    }

    /** Creates a result without kerning and other features, which knows the marks. */
    private static GposPositioning withMarks(SortedMap<Integer, Lookup> lookups, Optional<GdefTable> gdef) {
        List<MarkLookup> attachments = lookups.values().stream()
                .filter(MarkLookup.class::isInstance).map(MarkLookup.class::cast).toList();
        Optional<GdefTable> classes = gdef.filter(GdefTable::hasGlyphClasses);
        IntPredicate marks = classes.isPresent()
                ? glyphId -> classes.get().classOf(glyphId) == GdefTable.MARK
                : glyphId -> attachments.stream().anyMatch(lookup -> lookup.hasMark(glyphId));
        return new GposPositioning(lookups, new BitSet(), indexes(lookups), Map.of(), Optional.of(marks));
    }

    private static boolean isAdjustment(int type) {
        return type == SINGLE_ADJUSTMENT || type == PAIR_ADJUSTMENT;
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
        SortedMap<Integer, Lookup> lookups = readLookups(gpos, gdef, indexes, GposPositioning::isAdjustment,
                new LayoutBudget("GPOS selection", MAX_SUBTABLES, MAX_BYTES));
        features.values().removeIf(lookupsOfFeature -> lookupsOfFeature.stream().noneMatch(lookups::containsKey));
        return lookups.isEmpty()
                ? Optional.empty()
                : Optional.of(new GposPositioning(
                        lookups, new BitSet(), indexes(lookups), features, Optional.empty()));
    }

    /**
     * Combines two different parts, such as the kerning with other features or with marks. All lookups apply in the
     * order of the font. A lookup in both parts applies once, and counts as kerning if it does so in either of them.
     *
     * @throws IllegalArgumentException if the parts are from different instances of the font
     */
    static Optional<GposPositioning> combine(Optional<GposPositioning> first, Optional<GposPositioning> second) {
        if (first.isEmpty() || second.isEmpty()) {
            return first.or(() -> second);
        }
        if (first.get().variations != second.get().variations) {
            throw new IllegalArgumentException("The parts are from different instances");
        }
        SortedMap<Integer, Lookup> lookups = new TreeMap<>(first.get().lookups);
        lookups.putAll(second.get().lookups);
        BitSet kerning = (BitSet) first.get().kerning.clone();
        kerning.or(second.get().kerning);
        BitSet others = (BitSet) first.get().otherFeatures.clone();
        others.or(second.get().otherFeatures);
        Map<String, BitSet> features = new HashMap<>(first.get().features);
        features.putAll(second.get().features);
        Optional<IntPredicate> marks = first.get().marks;
        Optional<IntPredicate> otherMarks = second.get().marks;
        // They only differ if the font does not classify its glyphs.
        marks = marks.isPresent() && otherMarks.isPresent()
                ? Optional.of(marks.get().or(otherMarks.get())) : marks.or(() -> otherMarks);
        return Optional.of(new GposPositioning(
                lookups, kerning, others, features, marks, first.get().variations));
    }

    /** Returns the lookups of the supported types that can match any glyph. */
    private static SortedMap<Integer, Lookup> readLookups(
            LayoutTable gpos, Optional<GdefTable> gdef, BitSet indexes, IntPredicate isSupported, LayoutBudget budget)
            throws FontFormatException {
        SortedMap<Integer, Lookup> lookups = new TreeMap<>();
        for (int index : indexes.stream().toArray()) {
            LayoutTable.Lookup lookup = gpos.lookup(index);
            budget.useHeader(lookup);
            Optional<LookupSubtables> opened = LookupSubtables.open(lookup, EXTENSION, isSupported, budget);
            if (opened.isEmpty() || opened.get().readers().isEmpty()) {
                continue; // Extensions without any subtables do not even have a supported type.
            }
            List<FontReader> readers = opened.get().readers();
            boolean isExtension = lookup.type() == EXTENSION;
            switch (opened.get().type()) {
                case SINGLE_ADJUSTMENT -> {
                    List<SingleAdjustment> subtables = new ArrayList<>();
                    for (FontReader reader : readers) {
                        SingleAdjustment subtable = SingleAdjustment.read(reader, budget);
                        if (subtable.coverage.size() > 0) {
                            subtables.add(subtable);
                        }
                    }
                    if (!subtables.isEmpty()) {
                        lookups.put(index, new SingleLookup(GlyphFilter.create(lookup, gdef, budget), subtables));
                    }
                }
                case PAIR_ADJUSTMENT -> {
                    List<IndexedSubtable> subtables = readPairSubtables(readers, budget);
                    if (!subtables.isEmpty()) {
                        lookups.put(index, new PairLookup(
                                index, isExtension, GlyphFilter.create(lookup, gdef, budget), subtables));
                    }
                }
                case MARK_TO_BASE, MARK_TO_MARK -> {
                    List<MarkSubtable> subtables = new ArrayList<>();
                    for (int i = 0; i < readers.size(); i++) {
                        MarkSubtable subtable = MarkSubtable.read(readers.get(i), i, budget);
                        if (subtable.marks.size() > 0 && subtable.bases.size() > 0) {
                            subtables.add(subtable);
                        }
                    }
                    if (!subtables.isEmpty()) {
                        GlyphFilter filter = GlyphFilter.create(lookup, gdef, budget);
                        lookups.put(index, opened.get().type() == MARK_TO_BASE
                                ? new MarkToBaseLookup(index, isExtension, filter, subtables)
                                : new MarkToMarkLookup(index, isExtension, filter, subtables));
                    }
                }
                case MARK_TO_LIGATURE -> {
                    List<LigatureSubtable> subtables = new ArrayList<>();
                    for (int i = 0; i < readers.size(); i++) {
                        LigatureSubtable subtable = LigatureSubtable.read(readers.get(i), i, budget);
                        if (subtable.marks.size() > 0 && subtable.ligatures.size() > 0) {
                            subtables.add(subtable);
                        }
                    }
                    if (!subtables.isEmpty()) {
                        lookups.put(index, new MarkToLigatureLookup(
                                index, isExtension, GlyphFilter.create(lookup, gdef, budget), subtables));
                    }
                }
                default -> throw new AssertionError("Unexpected lookup type " + opened.get().type());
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
     * This does not tell which glyphs they affect. The kerning is not one of them, and neither are the marks.
     */
    Set<String> features() {
        return features.isEmpty() ? Set.of() : Set.copyOf(features.keySet());
    }

    /** Tells whether marks are attached to anything, and have no width. This does not depend on the text. */
    boolean attachesMarks() {
        return marks.isPresent();
    }

    /** Tells whether marks are attached to other marks. This does not depend on the text either. */
    boolean stacksMarks() {
        for (Lookup lookup : lookups.values()) {
            if (lookup instanceof MarkToMarkLookup) {
                return true;
            }
        }
        return false;
    }

    /**
     * Attachment of a mark to a base glyph, a ligature or an earlier mark.
     *
     * @param base           index in the run of the glyph that the mark is attached to
     * @param baseYPlacement vertical placement of this glyph from the lookups before the attachment, including its own
     *                       attachment. The mark does not follow it any further after that, unlike in the direction of
     *                       the line.
     */
    record Attachment(int base, MarkAttachment.Anchors anchors, long baseYPlacement) {

        /** Returns the distance from the baseline to the origin of the mark, without any values of later lookups. */
        long yPlacement() {
            return baseYPlacement + anchors.yOffset();
        }
    }

    /**
     * Sums of the values from all lookups for each glyph of a run.
     *
     * @param kerning           values from the {@code kern} feature
     * @param positioning       values from the other features, including adjustments of the {@code mark} feature
     * @param effectiveFeatures those of the {@link #features()} with a lookup that has a value other than zero for any
     *                          glyph. If several features share the lookup, all of them count, also with the kerning.
     * @param attachments       attachment of each glyph, or null for those that are not attached. It replaces any
     *                          placement from earlier lookups, so both kinds of values only have that of later ones.
     * @param marks             glyphs that have no width of their own, because marks are attached. Their values
     *                          do not have an advance either.
     */
    record Adjustments(
            ValueRecord[] kerning, ValueRecord[] positioning, Set<String> effectiveFeatures, Attachment[] attachments,
            BitSet marks) {

        /** Creates the result for a number of glyphs that nothing adjusts. */
        static Adjustments none(int count) {
            return new Adjustments(zeros(count), zeros(count), Set.of(), new Attachment[count], new BitSet());
        }

        private static ValueRecord[] zeros(int count) {
            ValueRecord[] values = new ValueRecord[count];
            Arrays.fill(values, ValueRecord.ZERO);
            return values;
        }
    }

    /** Returns the adjustments without explaining them, see {@link #adjustments(int[], Consumer)}. */
    Adjustments adjustments(int[] glyphIds) throws FontFormatException {
        return adjustments(glyphIds, PairAdjustment.NO_TRACE);
    }

    /** Applies all lookups to glyphs that all come from different characters. */
    Adjustments adjustments(int[] glyphIds, Consumer<PairAdjustment> trace) throws FontFormatException {
        return adjustments(glyphIds, new BitSet(), trace);
    }

    /** Applies all lookups to glyphs that are not related to any ligature. */
    Adjustments adjustments(int[] glyphIds, BitSet continuations, Consumer<PairAdjustment> trace)
            throws FontFormatException {
        return adjustments(
                glyphIds, continuations, Collections.nCopies(glyphIds.length, LigaturePart.NONE), trace);
    }

    /** Applies all lookups with the kerning of all glyphs. */
    Adjustments adjustments(
            int[] glyphIds, BitSet continuations, List<LigaturePart> ligatureParts, Consumer<PairAdjustment> trace)
            throws FontFormatException {
        return adjustments(glyphIds, continuations, ligatureParts, new BitSet(), trace);
    }

    /**
     * Applies all lookups to the glyphs of a run, which are listed from left to right after any substitutions.
     *
     * @param continuations glyphs that were expanded from the same one as the glyph before them. A mark only belongs to
     *                      them if they have anchors of their own, and otherwise to the first glyph of the expansion.
     * @param ligatureParts relation of each glyph to a ligature. It decides which component a mark is attached to.
     *                      Marks are not attached to each other if they belong to different ones.
     * @param unkerned      glyphs that no pair of the kerning can contain or cross, as if the run ended there. Single
     *                      adjustments still apply to them, and so do pairs of lookups that the kerning shares with
     *                      any other part, because these apply without the kerning as well.
     * @param trace         receives every pair that a lookup of the kerning matches, in the order of application, even
     *                      if its values are zero. Single adjustments and other features are not reported.
     */
    Adjustments adjustments(
            int[] glyphIds, BitSet continuations, List<LigaturePart> ligatureParts, BitSet unkerned,
            Consumer<PairAdjustment> trace) throws FontFormatException {
        Run run = new Run(glyphIds, continuations, ligatureParts, unkerned, this);
        BitSet effective = new BitSet();
        for (var entry : lookups.entrySet()) {
            int index = entry.getKey();
            boolean isKerning = kerning.get(index);
            effective.set(index, entry.getValue().apply(
                    run, isKerning ? run.kerning : run.positioning, isKerning ? trace : PairAdjustment.NO_TRACE));
        }
        return new Adjustments(
                run.kerning, run.positioning, featuresWith(effective), run.attachments, run.marks);
    }

    /** Returns the tags of the features with any of the given lookups. */
    private Set<String> featuresWith(BitSet effective) {
        if (features.isEmpty() || effective.isEmpty()) {
            return Set.of();
        }
        Set<String> tags = new HashSet<>();
        features.forEach((feature, indexes) -> {
            if (indexes.intersects(effective)) {
                tags.add(feature);
            }
        });
        return Set.copyOf(tags);
    }

    /** Glyphs of a run with the results of the lookups so far. */
    private static final class Run {

        private final int[] glyphIds;
        private final BitSet continuations;
        private final List<LigaturePart> ligatureParts;
        private final BitSet unkerned;
        private final BitSet otherFeatures;
        private final GposVariations variations;
        private final BitSet marks = new BitSet(); // only if they are attached
        private final ValueRecord[] kerning;
        private final ValueRecord[] positioning;
        private final Attachment[] attachments;

        Run(
                int[] glyphIds, BitSet continuations, List<LigaturePart> ligatureParts,
                BitSet unkerned, GposPositioning gpos) {
            this.unkerned = unkerned;
            otherFeatures = gpos.otherFeatures;
            variations = gpos.variations;
            this.glyphIds = glyphIds;
            this.continuations = continuations;
            this.ligatureParts = ligatureParts;
            kerning = Adjustments.zeros(glyphIds.length);
            positioning = Adjustments.zeros(glyphIds.length);
            attachments = new Attachment[glyphIds.length];
            Optional<IntPredicate> isMark = gpos.marks;
            if (isMark.isPresent()) {
                for (int i = 0; i < glyphIds.length; i++) {
                    if (isMark.get().test(glyphIds[i])) {
                        marks.set(i);
                    }
                }
            }
        }

        /** Use the same mark classification for filtering as for attachment and zeroing advances. */
        boolean skips(GlyphFilter filter, int index) {
            return marks.get(index) ? filter.skipsMark(glyphIds[index]) : filter.skips(glyphIds[index]);
        }

        /** Returns the part of a value that applies to a glyph, since the advance of marks is always zero. */
        ValueRecord effective(int index, ValueRecord value) {
            return marks.get(index) && value.xAdvance() != 0
                    ? new ValueRecord(value.xPlacement(), value.yPlacement(), 0) : value;
        }

        /** Tells whether the glyph before belongs to the same expansion. Marks in between separate its parts. */
        boolean continuesExpansion(int index) {
            return index > 0 && continuations.get(index) && !marks.get(index - 1);
        }

        /**
         * Attaches a mark to an earlier glyph, which replaces any earlier attachment and placement of the mark. The
         * vertical placement of a glyph that is attached itself is already complete, so a chain is never followed.
         */
        void attach(int mark, int base, MarkAttachment.Anchors anchors) {
            long yPlacement = (long) kerning[base].yPlacement() + positioning[base].yPlacement()
                    + (attachments[base] == null ? 0 : attachments[base].yPlacement());
            attachments[mark] = new Attachment(base, anchors, yPlacement);
            for (ValueRecord[] totals : List.of(kerning, positioning)) {
                totals[mark] = new ValueRecord(0, 0, totals[mark].xAdvance());
            }
        }
    }

    private sealed interface Lookup {

        /**
         * Goes over the run once and adds the values to the totals, or attaches marks.
         *
         * @param trace receives the pairs, if there are any
         * @return whether any value is not zero, or any mark is attached
         */
        boolean apply(Run run, ValueRecord[] totals, Consumer<PairAdjustment> trace) throws FontFormatException;
    }

    private record SingleLookup(GlyphFilter filter, List<SingleAdjustment> subtables) implements Lookup {

        @Override
        public boolean apply(Run run, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            int[] glyphIds = run.glyphIds;
            boolean isEffective = false;
            for (int i = 0; i < glyphIds.length; i++) {
                if (run.skips(filter, i)) {
                    continue;
                }
                for (SingleAdjustment subtable : subtables) {
                    Optional<ValueRecord> value = subtable.find(glyphIds[i], run.variations);
                    if (value.isPresent()) { // hides the later subtables, even if it is zero
                        ValueRecord effective = run.effective(i, value.get());
                        totals[i] = totals[i].plus(effective);
                        isEffective |= !effective.equals(ValueRecord.ZERO);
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
     * @param table  subtable that contains the records
     * @param values one or several records of the same format
     */
    private record SingleAdjustment(
            CoverageTable coverage, int valueFormat, boolean isShared, FontReader table, FontReader values) {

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
            return new SingleAdjustment(coverage, valueFormat, isShared, table, values);
        }

        /** Returns the value of a glyph, or empty if the next subtable should be tried. */
        Optional<ValueRecord> find(int glyphId, GposVariations variations) throws FontFormatException {
            int index = coverage.index(glyphId);
            if (index == CoverageTable.NOT_COVERED) {
                return Optional.empty();
            }
            int size = ValueRecord.size(valueFormat);
            return Optional.of(ValueRecord.read(
                    values.slice(isShared ? 0 : (long) index * size, size, "single value"), valueFormat,
                    table, variations));
        }
    }

    /** Subtable with its index in the lookup, where empty ones are left out. */
    private record IndexedSubtable(int index, PairSubtable subtable) {}

    private record PairLookup(int index, boolean isExtension, GlyphFilter filter, List<IndexedSubtable> subtables)
            implements Lookup {

        @Override
        public boolean apply(Run run, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            int[] glyphIds = run.glyphIds;
            // A shared lookup still applies through the other feature, just as it does with kerning off.
            boolean excludeDigits = !run.unkerned.isEmpty() && !run.otherFeatures.get(index);
            boolean isEffective = false;
            int left = -1;
            for (int right = 0; right < glyphIds.length; right++) {
                if (excludeDigits && run.unkerned.get(right)) {
                    // Even if the lookup would skip this glyph, never kern across it.
                    left = -1;
                    continue;
                }
                if (run.skips(filter, right)) {
                    continue;
                }
                if (left < 0) {
                    left = right;
                    continue;
                }
                int next = right;
                for (IndexedSubtable indexed : subtables) {
                    PairValues values = indexed.subtable().find(glyphIds[left], glyphIds[right], run.variations);
                    if (values == null) {
                        continue;
                    }
                    // This hides the later subtables, even if all values are zero.
                    ValueRecord leftValue = run.effective(left, values.left);
                    ValueRecord rightValue = values.right == null ? null : run.effective(right, values.right);
                    if (trace != PairAdjustment.NO_TRACE) {
                        trace.accept(new PairAdjustment(left, right, leftValue, Optional.ofNullable(rightValue),
                                new PairAdjustment.GposSource(index, indexed.index(), isExtension,
                                        indexed.subtable().classes(glyphIds[left], glyphIds[right]))));
                    }
                    totals[left] = totals[left].plus(leftValue);
                    isEffective |= !leftValue.equals(ValueRecord.ZERO);
                    if (rightValue != null) {
                        totals[right] = totals[right].plus(rightValue);
                        isEffective |= !rightValue.equals(ValueRecord.ZERO);
                        next = -1; // The right glyph cannot start another pair.
                    }
                    break;
                }
                left = next;
            }
            return isEffective;
        }
    }

    /**
     * Adjustments of both glyphs of a pair.
     *
     * @param right null if the subtable has no values for the right glyph
     */
    private record PairValues(ValueRecord left, ValueRecord right) {

        static int size(int leftFormat, int rightFormat) {
            return ValueRecord.size(leftFormat) + ValueRecord.size(rightFormat);
        }

        static PairValues read(
                FontReader reader, int leftFormat, int rightFormat, FontReader parent, GposVariations variations)
                throws FontFormatException {
            ValueRecord left = ValueRecord.read(reader, leftFormat, parent, variations);
            return new PairValues(
                    left, rightFormat == 0 ? null : ValueRecord.read(reader, rightFormat, parent, variations));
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

        /** Returns the values of a pair, or null if the next subtable should be tried. */
        PairValues find(int left, int right, GposVariations variations) throws FontFormatException;

        /** Returns the classes that the values of a pair belong to, or empty if the pair itself is listed. */
        Optional<PairAdjustment.ClassPair> classes(int left, int right);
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
        public PairValues find(int left, int right, GposVariations variations) throws FontFormatException {
            int index = coverage.index(left);
            if (index == CoverageTable.NOT_COVERED) {
                return null;
            }
            PairSet set = sets[index];
            int pair = Arrays.binarySearch(set.rightGlyphs, (char) right);
            return pair < 0
                    ? null : PairValues.read(set.values(pair), leftFormat, rightFormat, set.table, variations);
        }

        @Override
        public Optional<PairAdjustment.ClassPair> classes(int left, int right) {
            return Optional.empty();
        }
    }

    /**
     * Right glyphs in ascending order.
     *
     * @param table   table of the set, which offsets in the values are relative to instead of the subtable
     * @param records right glyph and values of each pair
     */
    private record PairSet(char[] rightGlyphs, FontReader table, FontReader records, int recordSize) {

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
            return new PairSet(rightGlyphs, table, records, recordSize);
        }

        FontReader values(int index) throws FontFormatException {
            return records.slice((long) index * recordSize + 2, recordSize - 2, "pair values");
        }
    }

    /**
     * Format 2: a matrix with values for each class of left glyphs and each class of right ones. It has every pair
     * whose left glyph is covered, including those with class 0, unless a class is outside of the matrix.
     *
     * @param table subtable that contains the matrix
     */
    private record ClassPairs(
            CoverageTable coverage, int leftFormat, int rightFormat, ClassDefTable leftClasses,
            ClassDefTable rightClasses, int leftCount, int rightCount, FontReader table, FontReader matrix)
            implements PairSubtable {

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
                    leftCount, rightCount, table, matrix);
        }

        @Override
        public boolean isEmpty() {
            return coverage.size() == 0 || leftCount == 0 || rightCount == 0;
        }

        @Override
        public PairValues find(int left, int right, GposVariations variations) throws FontFormatException {
            if (coverage.index(left) == CoverageTable.NOT_COVERED) {
                return null;
            }
            int leftClass = leftClasses.classOf(left);
            int rightClass = rightClasses.classOf(right);
            if (leftClass >= leftCount || rightClass >= rightCount) {
                return null;
            }
            int size = PairValues.size(leftFormat, rightFormat);
            long offset = ((long) leftClass * rightCount + rightClass) * size;
            return PairValues.read(
                    matrix.slice(offset, size, "pair values"), leftFormat, rightFormat, table, variations);
        }

        @Override
        public Optional<PairAdjustment.ClassPair> classes(int left, int right) {
            return Optional.of(new PairAdjustment.ClassPair(leftClasses.classOf(left), rightClasses.classOf(right)));
        }
    }

    /** Lookup that attaches marks to other glyphs. */
    private sealed interface MarkLookup extends Lookup {

        /** Tells whether any subtable has an anchor that only a mark can have. */
        boolean hasMark(int glyphId);
    }

    private record MarkToBaseLookup(int index, boolean isExtension, GlyphFilter filter, List<MarkSubtable> subtables)
            implements MarkLookup {

        @Override
        public boolean hasMark(int glyphId) {
            return subtables.stream().anyMatch(subtable -> subtable.marks.index(glyphId) != CoverageTable.NOT_COVERED);
        }

        @Override
        public boolean apply(Run run, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            boolean isEffective = false;
            // Consecutive marks have the same base. Each subtable looks for it only once, so the time does not depend
            // on how many parts it has to go back.
            int[] starts = null; // Without any marks, there is nothing to look for.
            int[] bases = null;
            int start = -1; // closest preceding non-mark, even if this lookup skips it
            for (int i = 1; i < run.glyphIds.length; i++) {
                if (!run.marks.get(i - 1)) {
                    start = i - 1;
                }
                if (start < 0 || run.skips(filter, i)) {
                    continue;
                }
                for (int j = 0; j < subtables.size(); j++) {
                    MarkSubtable subtable = subtables.get(j);
                    int mark = subtable.marks.index(run.glyphIds[i]);
                    if (mark == CoverageTable.NOT_COVERED) {
                        continue;
                    }
                    if (starts == null) {
                        starts = new int[subtables.size()];
                        bases = new int[subtables.size()];
                        Arrays.fill(starts, -1);
                    }
                    if (starts[j] != start) {
                        starts[j] = start;
                        bases[j] = subtable.findBase(run, start);
                    }
                    int base = subtable.bases.index(run.glyphIds[bases[j]]);
                    Optional<MarkAttachment.Anchors> anchors = base == CoverageTable.NOT_COVERED
                            ? Optional.empty() : subtable.anchors(mark, base, index, isExtension, run.variations);
                    if (anchors.isPresent()) {
                        run.attach(i, bases[j], anchors.get());
                        isEffective = true;
                        break;
                    }
                }
            }
            return isEffective;
        }
    }

    /**
     * Attaches every mark to a component of the closest preceding glyph that is not a mark, even if this lookup skips
     * it. The lookup only has to list this glyph as a ligature. Its class does not matter, and neither does whether a
     * substitution made it.
     *
     * <p>If a glyph was expanded and only its first part belongs to the ligature, the other ones are between them. Each
     * subtable ignores those that it does not list, even if there are marks around them. HarfBuzz does the same.
     */
    private record MarkToLigatureLookup(
            int index, boolean isExtension, GlyphFilter filter, List<LigatureSubtable> subtables)
            implements MarkLookup {

        @Override
        public boolean hasMark(int glyphId) {
            return subtables.stream().anyMatch(subtable -> subtable.marks.index(glyphId) != CoverageTable.NOT_COVERED);
        }

        @Override
        public boolean apply(Run run, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            boolean isEffective = false;
            // Each subtable goes over every glyph only once to look for the ligatures.
            int[] ends = null; // only needed for the first mark
            int[] found = null;
            for (int i = 1; i < run.glyphIds.length; i++) {
                if (run.skips(filter, i)) {
                    continue;
                }
                for (int j = 0; j < subtables.size(); j++) {
                    LigatureSubtable subtable = subtables.get(j);
                    int mark = subtable.marks.index(run.glyphIds[i]);
                    if (mark == CoverageTable.NOT_COVERED) {
                        continue;
                    }
                    if (ends == null) {
                        ends = new int[subtables.size()];
                        found = new int[subtables.size()];
                        Arrays.fill(found, -1);
                    }
                    for (int k = i - 1; k >= ends[j]; k--) {
                        if (!run.marks.get(k) && !subtable.ignores(run, k)) {
                            found[j] = k;
                            break;
                        }
                    }
                    ends[j] = i;
                    int base = found[j];
                    int ligature = base < 0 ? CoverageTable.NOT_COVERED : subtable.ligatures.index(run.glyphIds[base]);
                    if (ligature == CoverageTable.NOT_COVERED) {
                        continue;
                    }
                    int component = run.ligatureParts.get(i).componentOf(run.ligatureParts.get(base));
                    Optional<MarkAttachment.Anchors> anchors =
                            subtable.anchors(mark, ligature, component, index, isExtension, run.variations);
                    if (anchors.isPresent()) {
                        run.attach(i, base, anchors.get());
                        isEffective = true;
                        break;
                    }
                }
            }
            return isEffective;
        }
    }

    /**
     * Attaches every mark to the closest preceding glyph, if this is a mark too.
     *
     * <p>Only marks outside the selected class or set can be skipped when looking back. A base glyph or
     * ligature always separates the marks on either side of it.
     */
    private record MarkToMarkLookup(int index, boolean isExtension, GlyphFilter filter, List<MarkSubtable> subtables)
            implements MarkLookup {

        @Override
        public boolean hasMark(int glyphId) {
            return subtables.stream().anyMatch(subtable -> subtable.marks.index(glyphId) != CoverageTable.NOT_COVERED
                    || subtable.bases.index(glyphId) != CoverageTable.NOT_COVERED);
        }

        @Override
        public boolean apply(Run run, ValueRecord[] totals, Consumer<PairAdjustment> trace)
                throws FontFormatException {
            boolean isEffective = false;
            int preceding = -1; // closest one that is not skipped, so marks in between never have to be searched
            for (int i = 0; i < run.glyphIds.length; i++) {
                int glyphId = run.glyphIds[i];
                if (preceding >= 0 && run.marks.get(preceding) && !run.skips(filter, i)
                        && run.ligatureParts.get(i).canStackOn(run.ligatureParts.get(preceding))) {
                    Optional<MarkAttachment.Anchors> anchors = find(run, glyphId, run.glyphIds[preceding]);
                    if (anchors.isPresent()) {
                        run.attach(i, preceding, anchors.get());
                        isEffective = true;
                    }
                }
                if (!run.marks.get(i) || !filter.excludesMark(glyphId)) {
                    preceding = i;
                }
            }
            return isEffective;
        }

        /** Returns the anchors from the first subtable that has both of them. */
        private Optional<MarkAttachment.Anchors> find(Run run, int glyphId, int precedingId)
                throws FontFormatException {
            for (MarkSubtable subtable : subtables) {
                int mark = subtable.marks.index(glyphId);
                int base = mark == CoverageTable.NOT_COVERED
                        ? CoverageTable.NOT_COVERED : subtable.bases.index(precedingId);
                if (base != CoverageTable.NOT_COVERED) {
                    Optional<MarkAttachment.Anchors> anchors =
                            subtable.anchors(mark, base, index, isExtension, run.variations);
                    if (anchors.isPresent()) {
                        return anchors;
                    }
                }
            }
            return Optional.empty();
        }
    }

    /** Reads an anchor in advance. The offset is relative to a table, whose reader is behind the header. */
    private static void checkAnchor(FontReader table, int offset, LayoutBudget budget) throws FontFormatException {
        FontReader anchor = LayoutTable.open(table, offset, table.position(), "anchor");
        MarkAttachment.Anchor.read(anchor, GposVariations.NONE); // Their variations are optional.
        budget.useBytes(anchor.position());
    }

    /**
     * Marks of a subtable. Every mark has one anchor and belongs to a class. The anchors are not stored, because a line
     * only needs a few of them.
     *
     * @param coverage marks in the order of the records
     * @param table    table that the offsets in the records are relative to
     * @param records  class and offset of the anchor for each mark
     */
    private record MarkArray(CoverageTable coverage, int classCount, FontReader table, FontReader records) {

        /** Reads the table from a reader positioned at its start, but does not check the anchors yet. */
        static MarkArray read(CoverageTable coverage, int classCount, FontReader table, LayoutBudget budget)
                throws FontFormatException {
            int count = table.readUInt16();
            FontReader records = table.readSlice(count * 4L, "mark records");
            budget.useBytes(table.position());
            if (coverage.size() > count) {
                throw table.error(coverage.size() + " marks are covered, but there are only " + count);
            }
            return new MarkArray(coverage, classCount, table, records);
        }

        /** Checks the classes and reads all anchors once. */
        void checkAnchors(LayoutBudget budget) throws FontFormatException {
            FontReader reader = records.sliceFrom(0, "mark records");
            for (int i = 0; i < coverage.size(); i++) {
                int markClass = reader.readUInt16();
                if (markClass >= classCount) {
                    throw reader.error(4 * i, "class " + markClass + " of mark " + i
                            + " is out of range, class count is " + classCount);
                }
                checkAnchor(table, reader.readUInt16(), budget);
            }
        }

        int size() {
            return coverage.size();
        }

        /** Returns the index of a mark, or {@link CoverageTable#NOT_COVERED}. */
        int index(int glyphId) {
            return coverage.index(glyphId);
        }

        int classOf(int mark) throws FontFormatException {
            return records.slice(4L * mark, 2, "class of a mark").readUInt16();
        }

        MarkAttachment.Anchor anchor(int mark, GposVariations variations) throws FontFormatException {
            int offset = records.slice(4L * mark + 2, 2, "offset of a mark anchor").readUInt16();
            return MarkAttachment.Anchor.read(table.sliceFrom(offset, "mark anchor"), variations);
        }
    }

    /**
     * Attachments of marks to base glyphs, or to other marks, which has the same structure. Every base glyph can have
     * an anchor for each class of marks.
     *
     * @param index     index in the lookup
     * @param bases     base glyphs in the order of the matrix, or the marks that others are attached to
     * @param baseArray table that the offsets in the matrix are relative to
     * @param matrix    offsets of the anchors for each base glyph and class, or 0 if there is none
     */
    private record MarkSubtable(
            int index, MarkArray marks, CoverageTable bases, FontReader baseArray, FontReader matrix) {

        static MarkSubtable read(FontReader table, int index, LayoutBudget budget) throws FontFormatException {
            int format = table.readUInt16();
            if (format != 1) {
                throw table.error(0, "unsupported mark attachment format " + format);
            }
            int marksOffset = table.readUInt16();
            int basesOffset = table.readUInt16();
            int classCount = table.readUInt16();
            int markArrayOffset = table.readUInt16();
            int baseArrayOffset = table.readUInt16();
            int headerSize = table.position();
            budget.useBytes(headerSize);
            CoverageTable markCoverage = budget.readCoverage(
                    LayoutTable.open(table, marksOffset, headerSize, "mark coverage"));
            CoverageTable bases = budget.readCoverage(
                    LayoutTable.open(table, basesOffset, headerSize, "base coverage"));

            MarkArray marks = MarkArray.read(markCoverage, classCount,
                    LayoutTable.open(table, markArrayOffset, headerSize, "mark array"), budget);
            FontReader baseArray = LayoutTable.open(table, baseArrayOffset, headerSize, "base array");
            int baseCount = baseArray.readUInt16();
            FontReader matrix = baseArray.readSlice((long) baseCount * classCount * 2, "base anchors");
            budget.useBytes(baseArray.position());
            if (bases.size() > baseCount) {
                throw baseArray.error(bases.size() + " base glyphs are covered, but there are only " + baseCount);
            }

            marks.checkAnchors(budget);
            FontReader offsets = matrix.sliceFrom(0, "base anchors");
            for (long i = (long) bases.size() * classCount; i > 0; i--) {
                int offset = offsets.readUInt16();
                if (offset != 0) {
                    checkAnchor(baseArray, offset, budget);
                }
            }
            return new MarkSubtable(index, marks, bases, baseArray, matrix);
        }

        /**
         * Returns the base glyph for marks after a glyph. This is the glyph itself, unless it is a later part of an
         * expansion and has no anchors here.
         */
        int findBase(Run run, int start) {
            int base = start;
            while (run.continuesExpansion(base)
                    && bases.index(run.glyphIds[base]) == CoverageTable.NOT_COVERED) {
                base--;
            }
            return base;
        }

        /** Returns the anchors of two glyphs, or empty if the base glyph has none for the class of the mark. */
        Optional<MarkAttachment.Anchors> anchors(
                int mark, int base, int lookup, boolean isExtension, GposVariations variations)
                throws FontFormatException {
            int markClass = marks.classOf(mark);
            int baseOffset = matrix.slice(
                    2 * ((long) base * marks.classCount + markClass), 2, "base anchor").readUInt16();
            return baseOffset == 0 ? Optional.empty() : Optional.of(new MarkAttachment.Anchors(
                    MarkAttachment.Anchor.read(baseArray.sliceFrom(baseOffset, "base anchor"), variations),
                    marks.anchor(mark, variations), markClass, lookup, index, isExtension));
        }
    }

    /**
     * Attachments of marks to ligatures. Each ligature has its own table with one row for each component, which can
     * have an anchor for each class of marks.
     *
     * @param index         index in the lookup
     * @param ligatures     ligatures in the order of the offsets
     * @param ligatureArray table that the offsets are relative to
     * @param offsets       offsets of the table for each ligature, or 0 if it has no components
     */
    private record LigatureSubtable(
            int index, MarkArray marks, CoverageTable ligatures, FontReader ligatureArray, FontReader offsets) {

        static LigatureSubtable read(FontReader table, int index, LayoutBudget budget) throws FontFormatException {
            int format = table.readUInt16();
            if (format != 1) {
                throw table.error(0, "unsupported ligature attachment format " + format);
            }
            int marksOffset = table.readUInt16();
            int ligaturesOffset = table.readUInt16();
            int classCount = table.readUInt16();
            int markArrayOffset = table.readUInt16();
            int ligatureArrayOffset = table.readUInt16();
            int headerSize = table.position();
            budget.useBytes(headerSize);
            CoverageTable markCoverage = budget.readCoverage(
                    LayoutTable.open(table, marksOffset, headerSize, "mark coverage"));
            CoverageTable ligatures = budget.readCoverage(
                    LayoutTable.open(table, ligaturesOffset, headerSize, "ligature coverage"));
            MarkArray marks = MarkArray.read(markCoverage, classCount,
                    LayoutTable.open(table, markArrayOffset, headerSize, "mark array"), budget);
            FontReader ligatureArray = LayoutTable.open(table, ligatureArrayOffset, headerSize, "ligature array");
            int count = ligatureArray.readUInt16();
            FontReader offsets = ligatureArray.readSlice(count * 2L, "ligature offsets");
            budget.useBytes(ligatureArray.position());
            if (ligatures.size() > count) {
                throw ligatureArray.error(ligatures.size() + " ligatures are covered, but there are only " + count);
            }

            marks.checkAnchors(budget);
            FontReader reader = offsets.sliceFrom(0, "ligature offsets");
            BitSet checked = new BitSet(); // Ligatures often share a table.
            for (int i = 0; i < ligatures.size(); i++) {
                int offset = reader.readUInt16();
                if (offset != 0 && !checked.get(offset)) {
                    checked.set(offset);
                    checkComponents(LayoutTable.open(
                            ligatureArray, offset, ligatureArray.position(), "ligature " + i), classCount, budget);
                }
            }
            return new LigatureSubtable(index, marks, ligatures, ligatureArray, offsets);
        }

        /** Reads all anchors of a ligature once. Like those of the marks, they are not stored. */
        private static void checkComponents(FontReader table, int classCount, LayoutBudget budget)
                throws FontFormatException {
            int count = table.readUInt16();
            FontReader matrix = table.readSlice((long) count * classCount * 2, "component anchors");
            budget.useBytes(table.position());
            for (long i = (long) count * classCount; i > 0; i--) {
                int offset = matrix.readUInt16();
                if (offset != 0) {
                    checkAnchor(table, offset, budget);
                }
            }
        }

        /** Tells whether marks after a glyph can belong to an earlier one, because it is a part of an expansion. */
        boolean ignores(Run run, int index) {
            return run.ligatureParts.get(index).isLaterPart()
                    && ligatures.index(run.glyphIds[index]) == CoverageTable.NOT_COVERED;
        }

        /**
         * Returns the anchors of a mark and a component of a ligature, or empty if this component has none for the
         * class of the mark. No other component is tried then.
         *
         * @param markComponent number of the component that the mark belongs to, or 0 if it follows the ligature
         */
        Optional<MarkAttachment.Anchors> anchors(
                int mark, int ligature, int markComponent, int lookup, boolean isExtension,
                GposVariations variations) throws FontFormatException {
            int offset = offsets.slice(2L * ligature, 2, "ligature offset").readUInt16();
            if (offset == 0) {
                return Optional.empty();
            }
            FontReader table = ligatureArray.sliceFrom(offset, "ligature");
            int count = table.readUInt16();
            if (count == 0) {
                return Optional.empty();
            }
            int number = markComponent == 0 ? count : Math.min(markComponent, count);
            int markClass = marks.classOf(mark);
            int anchorOffset = table.slice(
                    2 + 2 * ((long) (number - 1) * marks.classCount + markClass), 2, "component anchor").readUInt16();
            return anchorOffset == 0 ? Optional.empty() : Optional.of(new MarkAttachment.Anchors(
                    MarkAttachment.Anchor.read(table.sliceFrom(anchorOffset, "component anchor"), variations),
                    marks.anchor(mark, variations), markClass, lookup, index, isExtension,
                    Optional.of(new MarkAttachment.Component(number, count, markComponent))));
        }
    }
}

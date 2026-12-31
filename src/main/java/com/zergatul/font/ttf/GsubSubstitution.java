package com.zergatul.font.ttf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Selected substitutions in {@code GSUB} for one script and language, see {@link Substitutions}.
 *
 * <p>These lookups are used, including those in extension subtables (type 7):
 *
 * <ul>
 * <li>Single substitutions (type 1) replace one glyph.
 * <li>Multiple substitutions (type 2) replace one glyph by a sequence of one or more.
 * <li>Alternates (type 3) offer several glyphs for one. The first one is used, since a feature is either on or off.
 * <li>Ligatures (type 4) combine several glyphs.
 * <li>Contextual (type 5) and chained contextual ones (type 6) in format 3 apply other lookups to certain glyphs of a
 *     sequence. These nested lookups do not have to belong to a feature, and do not apply anywhere else then.
 * </ul>
 *
 * <p>Other types, and contextual lookups with a subtable in format 1 or 2, are left out, while the remaining lookups
 * still apply. If a context needs such a lookup, it matches as usual and hides later subtables, but changes nothing.
 *
 * <p>The lookups that are used are checked in advance, including nested ones. For alternate sets only the first
 * glyph ID is checked, since the others are never selected. If any part of the data used is malformed or
 * refers to a glyph that does not exist, reading fails instead of returning a part of the substitutions. Applying them
 * cannot fail afterwards, but is given up as a whole if it takes too many steps or too many levels of nested lookups,
 * or if it creates too many glyphs.
 *
 * <p>Within a run, lookups only see the glyphs of one {@linkplain SubstitutedGlyph#segmentIndex() segment} at a time,
 * as if the text started and ended there. This applies to ligatures and to contexts, including the glyphs around their
 * input, because fonts also build ligatures by replacing each glyph depending on its neighbors. The limits are still
 * those of the whole run.
 *
 * <p>Applying the lookups does not change them, and each run has its own buffer, cursors and limits. The result can thus
 * be used for any number of runs. It refers to the data of the font through {@link GdefTable}.
 */
final class GsubSubstitution {

    private static final int SINGLE = 1;
    private static final int MULTIPLE = 2;
    private static final int ALTERNATE = 3;
    private static final int LIGATURE = 4;
    private static final int CONTEXT = 5;
    private static final int CHAINED_CONTEXT = 6;
    private static final int EXTENSION = 7;

    static final int MAX_SUBTABLES = 1 << 12;

    /** Limit for all lookups together, where data that is used several times counts each time. */
    static final int MAX_BYTES = 1 << 22;

    /**
     * Limits the work for a run in proportion to its length. Trying a subtable, a ligature, or a glyph of a ligature or
     * context is a step, and so is skipping a glyph during this, applying a nested lookup, or creating a glyph of a
     * sequence. Icon fonts can have hundreds of ligatures with the same first glyph, but not as many as this.
     */
    static final int MAX_STEPS_PER_GLYPH = 1 << 12;

    /**
     * Limits how many glyphs multiple substitutions can add to a run in total, even if ligatures remove them again.
     * This is the number for each original glyph, in addition to {@link #MIN_ADDITIONS} for the whole line. Fonts
     * rarely add more than two or three, but a few characters stand for entire phrases.
     */
    static final int MAX_ADDITIONS_PER_GLYPH = 8;
    static final int MIN_ADDITIONS = 1 << 12;

    /**
     * Limits the total number of characters that the resulting glyphs refer to, and the work to find them. After an
     * expansion, several glyphs can stand for all characters of a long ligature. This is the number for each original
     * glyph, in addition to {@link #MIN_SOURCES} for the whole line.
     */
    static final int MAX_SOURCES_PER_GLYPH = 16;
    static final int MIN_SOURCES = 1 << 16;

    /** The fixed allowances are shared across a line. Splitting it into fallback runs must not multiply them. */
    static final class ExpansionBudget {
        long additions = MIN_ADDITIONS;
        long sources = MIN_SOURCES;
    }

    /**
     * Number of levels below a lookup of a feature. Contextual lookups can refer to each other in a cycle, which is
     * fine as long as it ends at some glyph. HarfBuzz has the same limit.
     */
    static final int MAX_NESTING = 64;

    private final List<Lookup> lookups; // in the order of application, each with at least one subtable
    private final Map<Integer, Lookup> lookupsByIndex; // includes nested ones
    private final Map<String, BitSet> features; // indexes of the lookups of each selected feature that has any
    private final Set<String> featureSet; // the tags alone, so that runs can share them

    private GsubSubstitution(
            List<Lookup> lookups, Map<Integer, Lookup> lookupsByIndex, Map<String, BitSet> features) {
        this.lookups = lookups;
        this.lookupsByIndex = lookupsByIndex;
        this.features = features;
        featureSet = Set.copyOf(features.keySet());
    }

    /** Reads the substitutions of {@link Substitutions#STANDARD}. */
    static Optional<GsubSubstitution> read(
            LayoutTable gsub, Optional<GdefTable> gdef, int numGlyphs, String script, String language)
            throws FontFormatException {
        return read(gsub, gdef, numGlyphs, script, language, Substitutions.STANDARD);
    }

    /**
     * Reads the substitutions, or returns empty if none are selected, or if the font has none for this script and
     * language that are supported. See {@link LayoutTable#languageSystem} for how these are selected.
     *
     * <p>All features together use each lookup once, in the order of the font. One that is missing has no effect.
     *
     * @param gdef classes of the glyphs. Without them, lookups do not skip any glyphs.
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GsubSubstitution> read(
            LayoutTable gsub, Optional<GdefTable> gdef, int numGlyphs, String script, String language,
            Substitutions requested) throws FontFormatException {
        if (requested.equals(Substitutions.NONE)) {
            LayoutTable.parseTag(script);
            LayoutTable.parseTag(language);
            return Optional.empty();
        }
        Optional<LayoutTable.LanguageSystem> system = gsub.languageSystem(script, language);
        if (system.isEmpty()) {
            return Optional.empty();
        }
        BitSet indexes = system.get().requiredLookupIndexes();
        Map<String, BitSet> features = requested.addLookups(system.get(), indexes);
        Map<Integer, Lookup> lookupsByIndex = new LookupReader(gsub, gdef, numGlyphs).read(indexes);
        List<Lookup> lookups = indexes.stream().mapToObj(lookupsByIndex::get).filter(Objects::nonNull).toList();
        features.values().removeIf(lookupsOfFeature -> lookupsOfFeature.stream().noneMatch(
                lookupsByIndex::containsKey));
        return lookups.isEmpty()
                ? Optional.empty()
                : Optional.of(new GsubSubstitution(lookups, lookupsByIndex, features));
    }

    /**
     * Returns the tags of the selected features that have any supported lookup, see {@link Substitutions#features()}.
     * This does not tell which glyphs they affect.
     */
    List<String> features() {
        return List.copyOf(features.keySet());
    }

    /** Returns the same as {@link #features()} without their order. The set is unmodifiable and always the same. */
    Set<String> featureSet() {
        return featureSet;
    }

    /**
     * Applies all lookups to the glyphs of a run, which are listed from left to right. Each lookup goes over the result
     * of the previous ones once, and does not look at its own output again, except as the context before a glyph.
     *
     * @return empty if this would take more than {@link #MAX_STEPS_PER_GLYPH} for each glyph on average, or more than
     *         {@link #MAX_NESTING}, {@link #MAX_ADDITIONS_PER_GLYPH} or {@link #MAX_SOURCES_PER_GLYPH}. The run should
     *         then be used without any substitutions.
     */
    Optional<List<SubstitutedGlyph>> apply(List<SubstitutedGlyph> glyphs) {
        return apply(glyphs, _ -> {});
    }

    /**
     * Returns the same as {@link #apply(List)}.
     *
     * @param trace receives those of the {@link #features()} with a lookup that changed any glyph, each of them once.
     *              If several features share the lookup, all of them count. Receives nothing if the result is empty.
     */
    Optional<List<SubstitutedGlyph>> apply(List<SubstitutedGlyph> glyphs, Consumer<String> trace) {
        return apply(glyphs, trace, new ExpansionBudget());
    }

    Optional<List<SubstitutedGlyph>> apply(
            List<SubstitutedGlyph> glyphs, Consumer<String> trace, ExpansionBudget budget) {
        Application application = new Application(glyphs, budget);
        BitSet effective = new BitSet();
        for (Lookup lookup : lookups) {
            int changes = application.buffer.changes();
            if (!application.apply(lookup)) {
                return Optional.empty();
            }
            effective.set(lookup.index, application.buffer.changes() != changes);
        }
        Optional<List<SubstitutedGlyph>> result = application.buffer.glyphs(budget);
        if (result.isPresent()) {
            features.forEach((feature, indexes) -> {
                if (indexes.intersects(effective)) {
                    trace.accept(feature);
                }
            });
        }
        return result;
    }

    private record Lookup(int index, GlyphFilter filter, List<Subtable> subtables) {}

    /**
     * What a subtable does with the current glyph and the ones after it that are not skipped.
     *
     * @param length   number of these glyphs, including the current one
     * @param glyphId  the glyph that replaces all of them, unless there is a sequence or actions
     * @param sequence at least 2 glyphs that replace the current one instead, or null
     * @param actions  nested lookups to apply instead, or null
     */
    private record Match(int length, int glyphId, char[] sequence, Action[] actions) {

        static Match replacement(int length, int glyphId) {
            return new Match(length, glyphId, null, null);
        }

        static Match expansion(char[] sequence) {
            return sequence.length == 1 ? replacement(1, sequence[0]) : new Match(1, 0, sequence, null);
        }

        static Match context(int length, Action[] actions) {
            return new Match(length, 0, null, actions);
        }
    }

    /**
     * Application of a nested lookup.
     *
     * @param sequenceIndex index of the glyph in the input, as the previous actions have left it. They can also have
     *                      added glyphs, so the index can be greater than the original length allows.
     */
    private record Action(int sequenceIndex, int lookupIndex) {}

    // Application

    /** Application of all lookups to one run. */
    private final class Application {

        private static final int NO_MATCH = -1;

        private final SubstitutionBuffer buffer;
        private final List<SubstitutionBuffer.Cursor> cursors = new ArrayList<>(); // by level of nesting

        Application(List<SubstitutedGlyph> glyphs, ExpansionBudget budget) {
            buffer = new SubstitutionBuffer(glyphs, (long) MAX_STEPS_PER_GLYPH * glyphs.size(),
                    budget.additions + (long) MAX_ADDITIONS_PER_GLYPH * glyphs.size());
        }

        /** Goes over the run once. Returns false if it has to be given up. */
        boolean apply(Lookup lookup) {
            int next;
            for (int position = buffer.first(); position != buffer.end(); position = next) {
                int matchEnd = lookup.filter.skips(buffer.glyphId(position)) ? NO_MATCH : apply(lookup, position, 0);
                if (buffer.isExhausted()) {
                    return false;
                }
                // This is after all glyphs that were added to the match. Nested lookups can also remove some after it.
                next = matchEnd == NO_MATCH ? buffer.next(position) : buffer.remaining(matchEnd);
            }
            return true;
        }

        /**
         * Applies the first subtable that matches at a position.
         *
         * @return the position after the last glyph of the match, which may have been removed since
         */
        private int apply(Lookup lookup, int position, int level) {
            if (level > MAX_NESTING) {
                buffer.giveUp();
                return NO_MATCH;
            }
            if (level == cursors.size()) {
                cursors.add(buffer.new Cursor());
            }
            SubstitutionBuffer.Cursor cursor = cursors.get(level);
            cursor.moveTo(position, lookup.filter);
            for (Subtable subtable : lookup.subtables) {
                Match match = buffer.useStep() ? subtable.find(buffer, cursor) : null;
                if (buffer.isExhausted()) {
                    return NO_MATCH;
                }
                if (match != null) {
                    int matchEnd = buffer.next(cursor.positionAfter(match.length - 1));
                    if (match.actions != null) {
                        applyActions(match, cursor, level);
                    } else if (match.sequence != null) {
                        cursor.expand(match.sequence);
                    } else if (match.length == 1) {
                        cursor.replace(match.glyphId);
                    } else {
                        cursor.combine(match.glyphId, match.length);
                    }
                    return matchEnd;
                }
            }
            return NO_MATCH;
        }

        private void applyActions(Match match, SubstitutionBuffer.Cursor cursor, int level) {
            if (match.actions.length == 0) {
                return;
            }
            int[] input = new int[match.length];
            for (int i = 0; i < input.length; i++) {
                input[i] = cursor.positionAfter(i);
            }
            int count = input.length;
            for (Action action : match.actions) {
                if (!buffer.useStep()) {
                    return;
                }
                Lookup lookup = lookupsByIndex.get(action.lookupIndex);
                if (lookup == null || action.sequenceIndex >= count) {
                    continue; // It cannot match anything, or ligatures have shortened the input.
                }
                int size = buffer.size();
                int positionCount = buffer.positionCount();
                // The outer lookup chose this glyph, so it does not matter whether the nested one would skip it.
                apply(lookup, input[action.sequenceIndex], level + 1);
                if (buffer.isExhausted()) {
                    return;
                }
                int added = buffer.positionCount() - positionCount;
                if (added > 0) { // The size can still be the same, if a ligature followed.
                    if (!buffer.useSteps(count + added)) {
                        return;
                    }
                    input = buffer.follow(input, count, positionCount);
                    count = input.length;
                    if (buffer.isExhausted()) {
                        return;
                    }
                } else if (buffer.size() != size) {
                    if (!buffer.useSteps(count)) {
                        return;
                    }
                    count = buffer.retain(input, count);
                }
            }
        }
    }

    // Reading

    private record Header(LayoutTable.Lookup lookup, LookupSubtables subtables) {}

    /** Reads lookups and those nested in them, each of them once. */
    private static final class LookupReader {

        private final LayoutTable gsub;
        private final Optional<GdefTable> gdef;
        private final int numGlyphs;
        private final LayoutBudget budget = new LayoutBudget("GSUB selection", MAX_SUBTABLES, MAX_BYTES);

        private final Map<Integer, Optional<Header>> headers = new HashMap<>(); // empty for those that are left out
        private final BitSet requested = new BitSet();
        private final Queue<Integer> pending = new ArrayDeque<>();

        LookupReader(LayoutTable gsub, Optional<GdefTable> gdef, int numGlyphs) {
            this.gsub = gsub;
            this.gdef = gdef;
            this.numGlyphs = numGlyphs;
        }

        /** Returns the lookups by their index, except for those that are not supported or cannot match any glyph. */
        Map<Integer, Lookup> read(BitSet indexes) throws FontFormatException {
            Map<Integer, Lookup> lookups = new HashMap<>();
            indexes.stream().forEach(this::request);
            while (!pending.isEmpty()) {
                int index = pending.remove();
                Optional<Header> header = open(index);
                if (header.isPresent()) {
                    List<Subtable> subtables = readSubtables(header.get().subtables);
                    if (!subtables.isEmpty()) {
                        lookups.put(index, new Lookup(
                                index, GlyphFilter.create(header.get().lookup, gdef, budget), subtables));
                    }
                }
            }
            return lookups;
        }

        private void request(int index) {
            if (!requested.get(index)) {
                requested.set(index);
                pending.add(index);
            }
        }

        /** Opens the subtables of a lookup, or returns empty if it is not supported. */
        private Optional<Header> open(int index) throws FontFormatException {
            Optional<Header> known = headers.get(index);
            if (known != null) {
                return known;
            }
            LayoutTable.Lookup lookup = gsub.lookup(index);
            budget.useHeader(lookup);
            Optional<LookupSubtables> subtables = LookupSubtables.open(lookup, EXTENSION, type -> switch (type) {
                case SINGLE, MULTIPLE, ALTERNATE, LIGATURE, CONTEXT, CHAINED_CONTEXT -> true;
                default -> false;
            }, budget);
            Optional<Header> header = subtables.isEmpty() || hasUnsupportedContext(subtables.get())
                    ? Optional.empty()
                    : Optional.of(new Header(lookup, subtables.get()));
            headers.put(index, header);
            return header;
        }

        /**
         * Tells whether any subtable is contextual in format 1 or 2. The others cannot be used without it, because they
         * could replace glyphs that it protects.
         */
        private static boolean hasUnsupportedContext(LookupSubtables subtables) throws FontFormatException {
            if (subtables.type() != CONTEXT && subtables.type() != CHAINED_CONTEXT) {
                return false;
            }
            for (FontReader reader : subtables.readers()) {
                int format = reader.sliceFrom(0, "contextual substitution").readUInt16();
                if (format == 1 || format == 2) {
                    return true;
                }
            }
            return false;
        }

        /** Returns the subtables that can match any glyph. */
        private List<Subtable> readSubtables(LookupSubtables opened) throws FontFormatException {
            List<Subtable> subtables = new ArrayList<>();
            for (FontReader reader : opened.readers()) {
                Subtable subtable = switch (opened.type()) {
                    case SINGLE -> SingleSubstitution.read(reader, numGlyphs, budget);
                    case MULTIPLE -> MultipleSubstitution.read(reader, numGlyphs, budget);
                    case ALTERNATE -> AlternateSubstitution.read(reader, numGlyphs, budget);
                    case LIGATURE -> LigatureSubstitution.read(reader, numGlyphs, budget);
                    default -> readContext(reader, opened.type() == CHAINED_CONTEXT);
                };
                if (subtable.coverage().size() > 0) {
                    subtables.add(subtable);
                }
            }
            return subtables;
        }

        private ContextualSubstitution readContext(FontReader table, boolean isChained) throws FontFormatException {
            int format = table.readUInt16();
            if (format != 3) {
                throw table.error(0, "unsupported contextual substitution format " + format);
            }
            // Only the numbers are in a different order without a chain.
            FontReader before = isChained ? readOffsets(table, table.readUInt16(), "backtrack") : null;
            int inputCount = table.readUInt16();
            if (inputCount == 0) {
                throw table.error(table.position() - 2, "context without input glyphs");
            }
            int actionCount = isChained ? 0 : table.readUInt16();
            FontReader input = readOffsets(table, inputCount, "input");
            FontReader after = isChained ? readOffsets(table, table.readUInt16(), "lookahead") : null;
            if (isChained) {
                actionCount = table.readUInt16();
            }
            FontReader records = table.readSlice(actionCount * 4L, "sequence lookup records");
            budget.useBytes(table.position());
            return new ContextualSubstitution(
                    isChained ? readCoverages(table, before, "backtrack") : new CoverageTable[0],
                    readCoverages(table, input, "input"),
                    isChained ? readCoverages(table, after, "lookahead") : new CoverageTable[0],
                    Match.context(inputCount, readActions(records, actionCount, inputCount)));
        }

        private static FontReader readOffsets(FontReader table, int count, String name) throws FontFormatException {
            return table.readSlice(count * 2L, name + " coverage offsets");
        }

        private CoverageTable[] readCoverages(FontReader table, FontReader offsets, String name)
                throws FontFormatException {
            CoverageTable[] coverages = new CoverageTable[offsets.length() / 2];
            for (int i = 0; i < coverages.length; i++) {
                coverages[i] = budget.readCoverage(LayoutTable.open(
                        table, offsets.readUInt16(), table.position(), name + " coverage " + i));
            }
            return coverages;
        }

        /** Returns no actions if any of the lookups is not supported. Requests the lookups otherwise. */
        private Action[] readActions(FontReader records, int count, int inputCount) throws FontFormatException {
            Action[] actions = new Action[count];
            boolean canGrow = false;
            for (int i = 0; i < count; i++) {
                int sequenceIndex = records.readUInt16();
                // Once growth is possible, later actions need only the runtime check against the updated input.
                if (sequenceIndex >= inputCount && !canGrow) {
                    canGrow = canAddGlyphs(actions, i);
                    if (!canGrow) {
                        throw records.error(records.position() - 2, "sequence index " + sequenceIndex
                                + " is out of range, input glyph count is " + inputCount);
                    }
                }
                int lookupIndex = records.readUInt16();
                if (lookupIndex >= gsub.lookupCount()) {
                    throw records.error(records.position() - 2, "lookup index " + lookupIndex
                            + " is out of range, lookup count is " + gsub.lookupCount());
                }
                actions[i] = new Action(sequenceIndex, lookupIndex);
            }
            for (Action action : actions) {
                if (open(action.lookupIndex).isEmpty()) {
                    return new Action[0];
                }
            }
            for (Action action : actions) {
                request(action.lookupIndex);
            }
            return actions;
        }

        /**
         * Tells whether any of the first actions can make the input longer. For a nested context, this only means that
         * it could have such actions. If it does not, later actions beyond the input have no effect.
         */
        private boolean canAddGlyphs(Action[] actions, int count) throws FontFormatException {
            for (int i = 0; i < count; i++) {
                Optional<Header> header = open(actions[i].lookupIndex);
                if (header.isPresent()) {
                    int type = header.get().subtables.type();
                    if (type == MULTIPLE || type == CONTEXT || type == CHAINED_CONTEXT) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    // Subtables

    private sealed interface Subtable {

        /** Returns the covered first glyphs. */
        CoverageTable coverage();

        /**
         * Returns what to do with the glyph at the cursor, or null if the next subtable should be tried. The latter is
         * also the case if there were too many steps.
         */
        Match find(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor);
    }

    private static int checkGlyph(FontReader reader, int glyphId, int numGlyphs) throws FontFormatException {
        if (glyphId >= numGlyphs) {
            throw reader.error("glyph " + glyphId + " does not exist, glyph count is " + numGlyphs);
        }
        return glyphId;
    }

    /**
     * Type 1: a replacement for each covered glyph. Both formats are converted to the same representation.
     *
     * @param delta       number to add to the glyph ID modulo 65536 if there is no list
     * @param substitutes glyphs by coverage index, or null to use the delta
     */
    private record SingleSubstitution(CoverageTable coverage, int delta, char[] substitutes) implements Subtable {

        static SingleSubstitution read(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int format = table.readUInt16();
            return switch (format) {
                case 1 -> readDelta(table, numGlyphs, budget);
                case 2 -> readList(table, numGlyphs, budget);
                default -> throw table.error(0, "unsupported single substitution format " + format);
            };
        }

        private static SingleSubstitution readDelta(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int coverageOffset = table.readUInt16();
            int delta = table.readUInt16();
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            switch (coverage) {
                case CoverageTable.GlyphList list -> {
                    for (char glyphId : list.glyphIds()) {
                        checkRange(table, glyphId, glyphId, delta, numGlyphs);
                    }
                }
                case CoverageTable.Ranges(GlyphRanges ranges, _) -> {
                    for (int i = 0; i < ranges.count(); i++) {
                        checkRange(table, ranges.starts()[i], ranges.ends()[i], delta, numGlyphs);
                    }
                }
            }
            return new SingleSubstitution(coverage, delta, null);
        }

        /** Checks the results for a range without going over its glyphs. Those that do not exist do not matter. */
        private static void checkRange(FontReader table, int start, int end, int delta, int numGlyphs)
                throws FontFormatException {
            int last = Math.min(end, numGlyphs - 1);
            if (start > last) {
                return;
            }
            checkGlyph(table, start + delta & 0xFFFF, numGlyphs);
            checkGlyph(table, last + delta & 0xFFFF, numGlyphs);
            // If the result passes the highest glyph ID in between, it only stays valid if all of them exist.
            if ((start + delta & 0xFFFF) > (last + delta & 0xFFFF)) {
                checkGlyph(table, 0xFFFF, numGlyphs);
            }
        }

        private static SingleSubstitution readList(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int coverageOffset = table.readUInt16();
            int count = table.readUInt16();
            FontReader glyphs = table.readSlice(count * 2L, "substitute glyphs");
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            if (coverage.size() > count) {
                throw table.error(coverage.size() + " glyphs are covered, but there are only " + count
                        + " substitutes");
            }
            char[] substitutes = new char[coverage.size()];
            for (int i = 0; i < substitutes.length; i++) {
                substitutes[i] = (char) checkGlyph(glyphs, glyphs.readUInt16(), numGlyphs);
            }
            return new SingleSubstitution(coverage, 0, substitutes);
        }

        @Override
        public Match find(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor) {
            int glyphId = cursor.glyphId();
            int index = coverage.index(glyphId);
            return index == CoverageTable.NOT_COVERED ? null
                    : Match.replacement(1, substitutes == null ? glyphId + delta & 0xFFFF : substitutes[index]);
        }
    }

    /**
     * Type 2: a sequence of glyphs for each covered glyph.
     *
     * @param matches replacements by coverage index
     */
    private record MultipleSubstitution(CoverageTable coverage, Match[] matches) implements Subtable {

        static MultipleSubstitution read(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int format = table.readUInt16();
            if (format != 1) {
                throw table.error(0, "unsupported multiple substitution format " + format);
            }
            int coverageOffset = table.readUInt16();
            int count = table.readUInt16();
            FontReader offsets = table.readSlice(count * 2L, "sequence offsets");
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            if (coverage.size() > count) {
                throw table.error(coverage.size() + " glyphs are covered, but there are only " + count
                        + " sequences");
            }
            Map<Integer, Match> matchesByOffset = new HashMap<>(); // can be shared
            Match[] matches = new Match[coverage.size()];
            for (int i = 0; i < matches.length; i++) {
                int offset = offsets.readUInt16();
                Match match = matchesByOffset.get(offset);
                if (match == null) {
                    match = readSequence(
                            LayoutTable.open(table, offset, table.position(), "sequence " + i), numGlyphs, budget);
                    matchesByOffset.put(offset, match);
                }
                matches[i] = match;
            }
            return new MultipleSubstitution(coverage, matches);
        }

        /** OpenType does not allow a sequence without glyphs, although some shapers delete the glyph then. */
        private static Match readSequence(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int count = table.readUInt16();
            if (count == 0) {
                throw table.error(0, "sequence without glyphs");
            }
            FontReader glyphs = table.readSlice(count * 2L, "sequence glyphs");
            budget.useBytes(table.position());
            char[] sequence = new char[count];
            for (int i = 0; i < count; i++) {
                sequence[i] = (char) checkGlyph(glyphs, glyphs.readUInt16(), numGlyphs);
            }
            return Match.expansion(sequence);
        }

        @Override
        public Match find(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor) {
            int index = coverage.index(cursor.glyphId());
            return index == CoverageTable.NOT_COVERED ? null : matches[index];
        }
    }

    /**
     * Type 3: the first of the alternates for each covered glyph.
     *
     * @param substitutes glyphs by coverage index, or {@link #NO_ALTERNATES}
     */
    private record AlternateSubstitution(CoverageTable coverage, int[] substitutes) implements Subtable {

        /** Such a glyph is treated as if it was not covered, so later subtables can still match. */
        private static final int NO_ALTERNATES = -1;

        static AlternateSubstitution read(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int format = table.readUInt16();
            if (format != 1) {
                throw table.error(0, "unsupported alternate substitution format " + format);
            }
            int coverageOffset = table.readUInt16();
            int count = table.readUInt16();
            FontReader offsets = table.readSlice(count * 2L, "alternate set offsets");
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            if (coverage.size() > count) {
                throw table.error(coverage.size() + " glyphs are covered, but there are only " + count
                        + " alternate sets");
            }
            int[] substitutes = new int[coverage.size()];
            for (int i = 0; i < substitutes.length; i++) {
                substitutes[i] = readFirst(
                        LayoutTable.open(table, offsets.readUInt16(), table.position(), "alternate set " + i),
                        numGlyphs, budget);
            }
            return new AlternateSubstitution(coverage, substitutes);
        }

        /** The other glyphs of the set are never used, so only their number is checked. */
        private static int readFirst(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int count = table.readUInt16();
            FontReader glyphs = table.readSlice(count * 2L, "alternate glyphs");
            budget.useBytes(count == 0 ? 2 : 4);
            return count == 0 ? NO_ALTERNATES : checkGlyph(glyphs, glyphs.readUInt16(), numGlyphs);
        }

        @Override
        public Match find(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor) {
            int index = coverage.index(cursor.glyphId());
            return index == CoverageTable.NOT_COVERED || substitutes[index] == NO_ALTERNATES ? null
                    : Match.replacement(1, substitutes[index]);
        }
    }

    /**
     * Type 4: ligatures for each covered first glyph.
     *
     * @param sets indexed by the coverage index of the first glyph, each in the order of preference
     */
    private record LigatureSubstitution(CoverageTable coverage, Ligature[][] sets) implements Subtable {

        static LigatureSubstitution read(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int format = table.readUInt16();
            if (format != 1) {
                throw table.error(0, "unsupported ligature substitution format " + format);
            }
            int coverageOffset = table.readUInt16();
            int count = table.readUInt16();
            FontReader offsets = table.readSlice(count * 2L, "ligature set offsets");
            budget.useBytes(table.position());
            CoverageTable coverage = budget.readCoverage(
                    LayoutTable.open(table, coverageOffset, table.position(), "coverage"));
            if (coverage.size() > count) {
                throw table.error(coverage.size() + " glyphs are covered, but there are only " + count
                        + " ligature sets");
            }
            Map<Integer, Ligature[]> setsByOffset = new HashMap<>(); // can be shared
            Ligature[][] sets = new Ligature[coverage.size()][];
            for (int i = 0; i < sets.length; i++) {
                int offset = offsets.readUInt16();
                Ligature[] set = setsByOffset.get(offset);
                if (set == null) {
                    set = readSet(LayoutTable.open(table, offset, table.position(), "ligature set " + i),
                            numGlyphs, budget);
                    setsByOffset.put(offset, set);
                }
                sets[i] = set;
            }
            return new LigatureSubstitution(coverage, sets);
        }

        private static Ligature[] readSet(FontReader table, int numGlyphs, LayoutBudget budget)
                throws FontFormatException {
            int count = table.readUInt16();
            FontReader offsets = table.readSlice(count * 2L, "ligature offsets");
            budget.useBytes(table.position());
            Ligature[] ligatures = new Ligature[count];
            for (int i = 0; i < count; i++) {
                ligatures[i] = Ligature.read(
                        LayoutTable.open(table, offsets.readUInt16(), table.position(), "ligature " + i),
                        numGlyphs, budget);
            }
            return ligatures;
        }

        @Override
        public Match find(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor) {
            int index = coverage.index(cursor.glyphId());
            if (index != CoverageTable.NOT_COVERED) {
                for (Ligature ligature : sets[index]) {
                    if (!buffer.useStep()) {
                        return null;
                    }
                    if (ligature.matches(buffer, cursor)) {
                        return Match.replacement(1 + ligature.components.length, ligature.glyphId);
                    }
                }
            }
            return null;
        }
    }

    /** @param components glyphs after the first one, which can be none */
    private record Ligature(int glyphId, char[] components) {

        static Ligature read(FontReader table, int numGlyphs, LayoutBudget budget) throws FontFormatException {
            int glyphId = checkGlyph(table, table.readUInt16(), numGlyphs);
            int count = table.readUInt16(); // includes the first glyph
            if (count == 0) {
                throw table.error(2, "ligature without components");
            }
            FontReader reader = table.readSlice((count - 1) * 2L, "ligature components");
            budget.useBytes(table.position());
            char[] components = new char[count - 1];
            for (int i = 0; i < components.length; i++) {
                components[i] = (char) reader.readUInt16();
            }
            return new Ligature(glyphId, components);
        }

        /** Tells whether the glyphs after the current one, apart from skipped ones, are the components. */
        boolean matches(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor) {
            for (int i = 0; i < components.length; i++) {
                if (!buffer.useStep() || cursor.glyphAfter(i + 1) != components[i] || !cursor.canJoin(i + 1)) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * Types 5 and 6 in format 3: a sequence of glyphs, where every glyph has its own coverage table.
     *
     * @param before glyphs before the input, from the nearest one
     * @param input  at least one glyph, starting with the current one
     * @param after  glyphs after the input
     * @param match  the result, which is the same for all sequences and can have no actions
     */
    private record ContextualSubstitution(
            CoverageTable[] before, CoverageTable[] input, CoverageTable[] after, Match match) implements Subtable {

        @Override
        public CoverageTable coverage() {
            return input[0];
        }

        @Override
        public Match find(SubstitutionBuffer buffer, SubstitutionBuffer.Cursor cursor) {
            if (!covers(input[0], cursor.glyphId())) {
                return null;
            }
            for (int i = 1; i < input.length; i++) {
                if (!buffer.useStep() || !covers(input[i], cursor.glyphAfter(i)) || !cursor.canJoin(i)) {
                    return null;
                }
            }
            for (int i = 0; i < after.length; i++) {
                if (!buffer.useStep() || !covers(after[i], cursor.glyphAfter(input.length + i))) {
                    return null;
                }
            }
            for (int i = 0; i < before.length; i++) {
                if (!buffer.useStep() || !covers(before[i], cursor.glyphBefore(i + 1))) {
                    return null;
                }
            }
            return match;
        }

        private static boolean covers(CoverageTable coverage, int glyphId) {
            return coverage.index(glyphId) != CoverageTable.NOT_COVERED;
        }
    }
}

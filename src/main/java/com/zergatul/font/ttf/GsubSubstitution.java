package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Standard substitutions in {@code GSUB} for one script and language, see {@link Substitutions#STANDARD}.
 *
 * <p>Lookups that replace a single glyph (type 1) or combine several into a ligature (type 4) are used, including those
 * in extension subtables (type 7). Lookups of other types, such as contextual ones, are left out, while the remaining
 * ones still apply.
 *
 * <p>The lookups that are used are checked in advance. If any part of them is malformed or refers to a glyph that does
 * not exist, reading fails instead of returning a part of the substitutions. Applying them cannot fail afterwards, but
 * is given up as a whole if it takes too many steps.
 */
final class GsubSubstitution {

    /** Features that apply in addition to the required one. All of them together use each lookup once. */
    private static final List<String> FEATURES = List.of("rlig", "liga");

    private static final int SINGLE = 1;
    private static final int LIGATURE = 4;
    private static final int EXTENSION = 7;

    static final int MAX_SUBTABLES = 1 << 12;

    /** Limit for all lookups together, where data that is used several times counts each time. */
    static final int MAX_BYTES = 1 << 22;

    /**
     * Limits the work for a run in proportion to its length. Trying a subtable, a ligature or one of its components is
     * a step. Icon fonts can have hundreds of ligatures with the same first glyph, but not as many as this.
     */
    static final int MAX_STEPS_PER_GLYPH = 1 << 12;

    private final List<Lookup> lookups; // in the order of application, each with at least one subtable

    private GsubSubstitution(List<Lookup> lookups) {
        this.lookups = lookups;
    }

    /**
     * Reads the substitutions, or returns empty if the font has none for this script and language that are supported.
     * See {@link LayoutTable#languageSystem} for how these are selected.
     *
     * @param gdef classes of the glyphs. Without them, lookups do not skip any glyphs.
     * @throws IllegalArgumentException if a tag is not valid
     */
    static Optional<GsubSubstitution> read(
            LayoutTable gsub, Optional<GdefTable> gdef, int numGlyphs, String script, String language)
            throws FontFormatException {
        Optional<LayoutTable.LanguageSystem> system = gsub.languageSystem(script, language);
        if (system.isEmpty()) {
            return Optional.empty();
        }
        BitSet indexes = system.get().requiredLookupIndexes();
        for (String feature : FEATURES) {
            indexes.or(system.get().lookupIndexes(feature));
        }
        LayoutBudget budget = new LayoutBudget("standard substitutions", MAX_SUBTABLES, MAX_BYTES);
        List<Lookup> lookups = new ArrayList<>();
        for (int index : indexes.stream().toArray()) {
            LayoutTable.Lookup lookup = gsub.lookup(index);
            budget.useHeader(lookup);
            List<Subtable> subtables = readSubtables(lookup, numGlyphs, budget);
            if (!subtables.isEmpty()) {
                lookups.add(new Lookup(GlyphFilter.create(lookup, gdef, budget), subtables));
            }
        }
        return lookups.isEmpty() ? Optional.empty() : Optional.of(new GsubSubstitution(lookups));
    }

    /** Returns the subtables that can match any glyph, or an empty list if the type is not supported. */
    private static List<Subtable> readSubtables(LayoutTable.Lookup lookup, int numGlyphs, LayoutBudget budget)
            throws FontFormatException {
        Optional<LookupSubtables> opened = LookupSubtables.open(
                lookup, EXTENSION, type -> type == SINGLE || type == LIGATURE, budget);
        if (opened.isEmpty()) {
            return List.of();
        }
        List<Subtable> subtables = new ArrayList<>();
        for (FontReader reader : opened.get().readers()) {
            Subtable subtable = opened.get().type() == SINGLE
                    ? SingleSubstitution.read(reader, numGlyphs, budget)
                    : LigatureSubstitution.read(reader, numGlyphs, budget);
            if (subtable.coverage().size() > 0) {
                subtables.add(subtable);
            }
        }
        return subtables;
    }

    /**
     * Applies all lookups to the glyphs of a run, which are listed from left to right. Each lookup goes over the result
     * of the previous ones once, and does not look at its own output again.
     *
     * @return empty if this would take more than {@link #MAX_STEPS_PER_GLYPH} for each glyph on average. The run should
     *         then be used without any substitutions.
     */
    Optional<List<SubstitutedGlyph>> apply(List<SubstitutedGlyph> glyphs) {
        Buffer buffer = new Buffer(glyphs);
        for (Lookup lookup : lookups) {
            if (!buffer.apply(lookup)) {
                return Optional.empty();
            }
        }
        return Optional.of(buffer.glyphs());
    }

    private record Lookup(GlyphFilter filter, List<Subtable> subtables) {}

    /** What a subtable replaces the current glyph with, together with the ones after it that are not skipped. */
    private record Match(int glyphId, int length) {}

    // Application

    /**
     * Glyph while the lookups are applied. Marks that a ligature skips stay behind it and belong to the component that
     * they followed. This matters for later lookups, see {@link Buffer#canJoin}.
     *
     * @param ligature       number of the ligature that the glyph is or belongs to, or 0 if there is none
     * @param component      number of the component that the glyph belongs to, or 0 for the ligature itself
     * @param componentCount number of components of a ligature, or 1 for any other glyph
     */
    private record Item(
            int glyphId, List<ResolvedGlyph> characters, int ligature, int component, int componentCount) {

        boolean isLigature() {
            return ligature != 0 && component == 0;
        }

        boolean belongsToComponent() {
            return ligature != 0 && component != 0;
        }

        Item withGlyph(int glyphId) {
            return new Item(glyphId, characters, ligature, component, componentCount);
        }

        /**
         * Moves a glyph that belongs to a component to a new ligature, of which this component became a part.
         *
         * @param before number of components in the new ligature before the part
         * @param count  number of components in the part. A glyph that did not belong to any of them follows the last.
         */
        Item moveTo(int ligature, int before, int count) {
            int component = this.component == 0 ? count : Math.min(this.component, count);
            return new Item(glyphId, characters, ligature, before + component, 1);
        }
    }

    /** Glyphs of a run. Lookups remove glyphs only after a complete pass, so the effort for each is linear. */
    private static final class Buffer {

        private final Item[] items; // null for glyphs that the current lookup has removed
        private int size;
        private long remainingSteps;
        private int ligatureCount;

        // For the current lookup
        private final int[] positions; // of the glyphs that are not skipped
        private int count;
        private GlyphFilter filter;
        private final BitSet skippedLigatures = new BitSet();

        Buffer(List<SubstitutedGlyph> glyphs) {
            items = glyphs.stream().map(glyph -> new Item(glyph.glyphId(), glyph.characters(), 0, 0, 1))
                    .toArray(Item[]::new);
            size = items.length;
            positions = new int[size];
            remainingSteps = (long) MAX_STEPS_PER_GLYPH * size;
        }

        List<SubstitutedGlyph> glyphs() {
            List<SubstitutedGlyph> glyphs = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                glyphs.add(new SubstitutedGlyph(items[i].glyphId, items[i].characters));
            }
            return List.copyOf(glyphs);
        }

        /** Returns false if there are too many steps. The glyphs are not usable then. */
        boolean apply(Lookup lookup) {
            filter = lookup.filter;
            count = 0;
            skippedLigatures.clear();
            for (int i = 0; i < size; i++) {
                if (!filter.skips(items[i].glyphId)) {
                    positions[count++] = i;
                } else if (items[i].isLigature()) {
                    skippedLigatures.set(items[i].ligature);
                }
            }
            int next;
            for (int current = 0; current < count; current = next) {
                next = current + 1;
                for (Subtable subtable : lookup.subtables) {
                    if (--remainingSteps < 0) {
                        return false;
                    }
                    Match match = subtable.find(this, current);
                    if (match != null) {
                        next = current + match.length;
                        replace(current, match);
                        break;
                    }
                }
                if (remainingSteps < 0) {
                    return false;
                }
            }
            removeEmptyItems();
            return true;
        }

        private void removeEmptyItems() {
            int kept = 0;
            for (int i = 0; i < size; i++) {
                if (items[i] != null) {
                    items[kept++] = items[i];
                }
            }
            size = kept;
        }

        /** Returns a glyph that is not skipped. */
        Item item(int index) {
            return items[positions[index]];
        }

        /** Tells whether the glyphs after the current one, apart from skipped ones, are the given components. */
        boolean matches(int current, char[] components) {
            if (components.length >= count - current) {
                return false;
            }
            for (int i = 0; i < components.length; i++) {
                if (--remainingSteps < 0) {
                    return false;
                }
                Item next = item(current + 1 + i);
                if (next.glyphId != components[i] || !canJoin(item(current), next)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Tells whether two glyphs can become parts of the same ligature. Marks that belong to different components of
         * an earlier ligature cannot, even if they are now next to each other. HarfBuzz has the same rules.
         */
        private boolean canJoin(Item first, Item other) {
            if (first.belongsToComponent()) {
                return first.ligature == other.ligature && first.component == other.component
                        || skippedLigatures.get(first.ligature);
            }
            return !other.belongsToComponent() || first.ligature == other.ligature;
        }

        /** Replaces the current glyph and removes the others of the match. Skipped glyphs stay behind the new one. */
        private void replace(int current, Match match) {
            Item first = item(current);
            if (match.length == 1) {
                items[positions[current]] = first.withGlyph(match.glyphId);
                return;
            }
            // Marks that are combined with each other or with their base do not make up a ligature with components.
            boolean hasOnlyMarks = true;
            for (int i = 1; i < match.length; i++) {
                hasOnlyMarks &= filter.classOf(item(current + i).glyphId) == GdefTable.MARK;
            }
            int firstClass = filter.classOf(first.glyphId);
            boolean isMark = hasOnlyMarks && firstClass == GdefTable.MARK;
            boolean isLigature = !isMark && !(hasOnlyMarks && firstClass == GdefTable.BASE);
            int ligature = isLigature ? ++ligatureCount : 0;

            List<ResolvedGlyph> characters = new ArrayList<>(first.characters);
            Item last = first;
            int before = 0; // number of components before the last part
            for (int i = 1; i < match.length; i++) {
                int position = positions[current + i];
                if (isLigature) {
                    for (int j = positions[current + i - 1] + 1; j < position; j++) {
                        items[j] = items[j].moveTo(ligature, before, last.componentCount);
                    }
                }
                before += last.componentCount;
                last = items[position];
                characters.addAll(last.characters);
                items[position] = null;
            }
            // Glyphs that belong to the last part can follow it, if this was a ligature itself.
            if (!isMark && last.ligature != 0) {
                for (int j = positions[current + match.length - 1] + 1; j < size; j++) {
                    if (items[j].ligature != last.ligature || items[j].component == 0) {
                        break;
                    }
                    items[j] = items[j].moveTo(ligature, before, last.componentCount);
                }
            }
            // A mark can be combined with a ligature that has a later component.
            characters.sort(Comparator.comparingInt(ResolvedGlyph::textIndex));
            items[positions[current]] = isLigature
                    ? new Item(match.glyphId, List.copyOf(characters), ligature, 0, before + last.componentCount)
                    : new Item(match.glyphId, List.copyOf(characters),
                            first.ligature, first.component, first.componentCount);
        }
    }

    // Subtables

    private sealed interface Subtable {

        /** Returns the covered first glyphs. */
        CoverageTable coverage();

        /** Returns the replacement for a glyph that is not skipped, or null if the next subtable should be tried. */
        Match find(Buffer buffer, int current);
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
        public Match find(Buffer buffer, int current) {
            int glyphId = buffer.item(current).glyphId;
            int index = coverage.index(glyphId);
            return index == CoverageTable.NOT_COVERED ? null
                    : new Match(substitutes == null ? glyphId + delta & 0xFFFF : substitutes[index], 1);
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
        public Match find(Buffer buffer, int current) {
            int index = coverage.index(buffer.item(current).glyphId);
            if (index != CoverageTable.NOT_COVERED) {
                for (Ligature ligature : sets[index]) {
                    if (--buffer.remainingSteps < 0) {
                        return null;
                    }
                    if (buffer.matches(current, ligature.components)) {
                        return new Match(ligature.glyphId, 1 + ligature.components.length);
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
    }
}

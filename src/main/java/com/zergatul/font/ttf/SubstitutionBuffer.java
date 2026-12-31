package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Glyphs of a run while {@link GsubSubstitution} changes them, together with limits for the work on them.
 *
 * <p>Every glyph has a position that never changes. A ligature takes the position of its first component, and those of
 * the others are removed from a linked list. If a glyph is expanded into several ones, the first one takes its
 * position, and the others are linked behind it at new positions, which are never used again. The numbers of positions
 * are therefore not in the order of the glyphs. Contextual lookups can remember the positions of their input while
 * nested lookups change it, and no change moves the rest of the run.
 *
 * <p>Glyphs of different segments of the text do not see each other, so that all characters of a glyph always belong to
 * the same one.
 */
final class SubstitutionBuffer {

    /**
     * Relation of a glyph to ligatures. Marks that a ligature skips stay behind it and belong to the component that
     * they followed. This matters for later lookups, see {@link Cursor#canJoin}.
     *
     * @param ligature       number of the ligature that the glyph is or belongs to, or 0 if there is none
     * @param component      number of the component that the glyph belongs to, or 0 for the ligature itself
     * @param componentCount number of components of a ligature, or 1 for any other glyph
     * @param isLaterPart    see {@link LigaturePart#isLaterPart()}
     */
    private record Item(int ligature, int component, int componentCount, boolean isLaterPart) {

        /** Stands for all glyphs without any relation, which are most of them. */
        static final Item UNRELATED = new Item(0, 0, 1, false);

        boolean belongsToComponent() {
            return ligature != 0 && component != 0;
        }

        /**
         * Moves a glyph that belongs to a component to a new ligature, of which this component became a part.
         *
         * @param before number of components in the new ligature before the part
         * @param count  number of components in the part. A glyph that did not belong to any of them follows the last.
         */
        Item moveTo(int ligature, int before, int count) {
            int component = this.component == 0 ? count : Math.min(this.component, count);
            return new Item(ligature, before + component, 1, isLaterPart);
        }

        /**
         * Returns the number of components that the glyph adds behind others in a ligature. All parts of an expanded
         * glyph belong to the component of the first one, so that the numbers do not depend on the expansion. HarfBuzz
         * does the same.
         */
        int addedComponents() {
            return isLaterPart ? 0 : componentCount;
        }

        LigaturePart ligaturePart() {
            return ligature != 0 || isLaterPart
                    ? new LigaturePart(ligature, component, isLaterPart) : LigaturePart.NONE;
        }
    }

    private final List<SubstitutedGlyph> original;
    private Item[] items; // by position, null for those that were removed, and for the end
    private int[] glyphIds; // by position
    private int size;
    private int changes;
    private long remainingSteps;
    private long remainingAdditions;

    /** Position before the first glyph and after the last one. New positions follow it. */
    private final int end;
    private int positionCount; // including the end and removed ones

    // Links between the remaining glyphs. A removed one keeps its own, so that whoever is there can still leave it.
    private int[] next;
    private int[] previous;

    // The following arrays are only allocated when something needs them, since most runs hardly change.

    /** Segment that each glyph belongs to by position, or null if it is the same for all of them. */
    private int[] segments;

    /** Position that a glyph was expanded from, only for new positions. */
    private int[] parents = {};

    private int[] marks = {}; // used to follow the input of a context
    private int lastMark;

    /**
     * Where the characters of each glyph come from. Numbers below the end are original glyphs. The following ones are
     * unions of two others, so that neither combining long ligatures nor expanding them copies any characters.
     */
    private int[] sources;
    private int[] firstSources = {}; // by number after the end
    private int[] secondSources = {};
    private int unionCount;

    private int[] ligaturePositions = {};
    private int ligatureCount;

    /**
     * @param maxSteps     limit for the work, see {@link #useStep}
     * @param maxAdditions limit for the number of glyphs that are added, even if they are removed again
     */
    SubstitutionBuffer(List<SubstitutedGlyph> glyphs, long maxSteps, long maxAdditions) {
        original = glyphs;
        size = glyphs.size();
        end = size;
        positionCount = size + 1;
        remainingSteps = maxSteps;
        remainingAdditions = maxAdditions;
        items = new Item[positionCount];
        glyphIds = new int[positionCount];
        next = new int[positionCount];
        previous = new int[positionCount];
        sources = new int[positionCount];
        for (int i = 0; i < size; i++) {
            items[i] = Item.UNRELATED;
            glyphIds[i] = glyphs.get(i).glyphId();
            next[i] = i + 1;
            previous[i + 1] = i;
            sources[i] = i;
        }
        previous[0] = end;
        segments = segments(glyphs, positionCount);
    }

    private static int[] segments(List<SubstitutedGlyph> glyphs, int length) {
        // They are in the order of the text, so the first and the last one are enough to find out.
        if (glyphs.isEmpty() || glyphs.getFirst().segmentIndex() == glyphs.getLast().segmentIndex()) {
            return null;
        }
        int[] segments = new int[length];
        for (int i = 0; i < glyphs.size(); i++) {
            segments[i] = glyphs.get(i).segmentIndex();
        }
        return segments;
    }

    /**
     * Returns the glyphs from left to right. Their characters are in the order of the text, each of them once.
     *
     * @param budget extra space shared by all runs of a line, charged only if we keep this run's substitutions
     * @return empty if the limit is exceeded
     */
    Optional<List<SubstitutedGlyph>> glyphs(GsubSubstitution.ExpansionBudget budget) {
        if (changes == 0 && hasOnlySingleCharacters()) {
            return Optional.of(List.copyOf(original)); // A copy would be equal, and nothing counts against the budget.
        }
        List<List<ResolvedGlyph>> characters = new ArrayList<>(size);
        SourceCollector collector = new SourceCollector(
                budget.sources + (long) GsubSubstitution.MAX_SOURCES_PER_GLYPH * original.size());
        for (int position = first(); position != end; position = next[position]) {
            List<ResolvedGlyph> collected = collector.collect(sources[position]);
            if (collected == null) {
                return Optional.empty();
            }
            characters.add(collected);
        }
        // Unused per-glyph allowances do not accumulate for later runs.
        budget.additions = Math.min(budget.additions, remainingAdditions);
        budget.sources = Math.min(budget.sources, collector.remaining);
        Set<Integer> shared = positionCount == end + 1 ? Set.of() : sharedCharacters(characters);
        List<SubstitutedGlyph> glyphs = new ArrayList<>(size);
        for (int position = first(); position != end; position = next[position]) {
            List<ResolvedGlyph> own = characters.get(glyphs.size());
            boolean isExpanded = !shared.isEmpty()
                    && own.stream().anyMatch(character -> shared.contains(character.textIndex()));
            Item item = items[position];
            glyphs.add(new SubstitutedGlyph(glyphIds[position], own, isExpanded, item.ligaturePart()));
        }
        return Optional.of(List.copyOf(glyphs));
    }

    /** Tells whether the original glyphs are as in {@link SubstitutedGlyph#of}, without earlier substitutions. */
    private boolean hasOnlySingleCharacters() {
        for (SubstitutedGlyph glyph : original) {
            if (glyph.characters().size() != 1 || glyph.isExpanded()
                    || !glyph.ligaturePart().equals(LigaturePart.NONE)) {
                return false;
            }
        }
        return true;
    }

    /** Returns the text indices of the characters that belong to several glyphs. */
    private static Set<Integer> sharedCharacters(List<List<ResolvedGlyph>> characters) {
        Set<Integer> found = new HashSet<>();
        Set<Integer> shared = new HashSet<>();
        for (List<ResolvedGlyph> own : characters) {
            for (ResolvedGlyph character : own) {
                if (!found.add(character.textIndex())) {
                    shared.add(character.textIndex());
                }
            }
        }
        return shared;
    }

    /** Collects the characters of one glyph after the other. */
    private final class SourceCollector {

        private long remaining;
        private int[] visits; // number of the glyph that visited a source last, null without unions
        private int count;
        private int[] pending;
        private int lastSource = -1;
        private List<ResolvedGlyph> last;

        SourceCollector(long maxSources) {
            remaining = maxSources;
        }

        /** Returns the characters of a source, or null if there were too many. */
        List<ResolvedGlyph> collect(int source) {
            // Glyphs next to each other often come from the same expansion. They still count separately.
            if (source != lastSource) {
                last = source < end ? original.get(source).characters() : collectUnion(source);
                lastSource = source;
            }
            if (last != null) {
                remaining -= last.size();
            }
            return remaining < 0 ? null : last;
        }

        private List<ResolvedGlyph> collectUnion(int source) {
            if (visits == null) {
                visits = new int[end + unionCount];
                pending = new int[16];
            }
            count++;
            List<ResolvedGlyph> characters = new ArrayList<>();
            int pendingCount = 0;
            pending[pendingCount++] = source;
            while (pendingCount > 0) {
                int current = pending[--pendingCount];
                if (visits[current] == count) {
                    continue;
                }
                visits[current] = count;
                if (--remaining < 0) {
                    return null;
                }
                if (current < end) {
                    characters.addAll(original.get(current).characters());
                    continue;
                }
                pending = withCapacity(pending, pendingCount + 2);
                pending[pendingCount++] = firstSources[current - end];
                pending[pendingCount++] = secondSources[current - end]; // the shorter one for long ligatures
            }
            // A mark can be combined with a ligature that has a later component.
            characters.sort(Comparator.comparingInt(ResolvedGlyph::textIndex));
            List<ResolvedGlyph> unique = new ArrayList<>(characters.size());
            for (ResolvedGlyph character : characters) {
                if (unique.isEmpty() || unique.getLast().textIndex() != character.textIndex()) {
                    unique.add(character);
                }
            }
            return List.copyOf(unique);
        }
    }

    private static int[] withCapacity(int[] array, int length) {
        return length <= array.length
                ? array : Arrays.copyOf(array, Math.max(length, Math.max(16, 2 * array.length)));
    }

    /** Returns the current number of glyphs. */
    int size() {
        return size;
    }

    /** Returns the number of positions so far. It only grows, and only if glyphs are added. */
    int positionCount() {
        return positionCount;
    }

    /** Returns a number that differs from an earlier one if any glyph has been replaced since then. */
    int changes() {
        return changes;
    }

    /** Returns the position after the last glyph. */
    int end() {
        return end;
    }

    /** Returns the position of the first glyph, or the end if there is none. */
    int first() {
        return next[end];
    }

    /** Returns the position after another one, which can already be removed itself. */
    int next(int position) {
        return next[position];
    }

    /** Returns the given position, or the next one that still exists if it was removed. */
    int remaining(int position) {
        while (position != end && items[position] == null) {
            position = next[position];
        }
        return position;
    }

    int glyphId(int position) {
        return glyphIds[position];
    }

    /** Returns the number of leading positions that remain in an array after those that were removed are left out. */
    int retain(int[] positions, int count) {
        int kept = 0;
        for (int i = 0; i < count; i++) {
            if (items[positions[i]] != null) {
                positions[kept++] = positions[i];
            }
        }
        return kept;
    }

    /**
     * Returns the positions of a sequence after a part of it was expanded, from left to right. Glyphs that come from
     * those of the sequence belong to it as well, and removed ones do not. Its first glyph must still exist. The result
     * is not complete if this takes too many steps.
     *
     * @param known number of positions before the change
     */
    int[] follow(int[] positions, int count, int known) {
        marks = withCapacity(marks, positionCount);
        int mark = ++lastMark;
        int remaining = 0;
        for (int i = 0; i < count; i++) {
            marks[positions[i]] = mark;
            remaining += items[positions[i]] == null ? 0 : 1;
        }
        for (int position = known; position < positionCount; position++) {
            if (marks[parents[position]] == mark) { // Its parent comes first, even if it is new itself.
                marks[position] = mark;
                remaining += items[position] == null ? 0 : 1;
            }
        }
        int[] followed = new int[remaining];
        int found = 0;
        for (int position = positions[0]; found < remaining && useStep(); position = next[position]) {
            if (marks[position] == mark) {
                followed[found++] = position;
            }
        }
        return followed;
    }

    // Limits

    /** Counts a small piece of work, and returns false if there were too many. The glyphs are not usable then. */
    boolean useStep() {
        return useSteps(1);
    }

    boolean useSteps(int count) {
        remainingSteps = isExhausted() ? -1 : remainingSteps - count;
        return !isExhausted();
    }

    boolean isExhausted() {
        return remainingSteps < 0;
    }

    /** Behaves as if there were too many steps. */
    void giveUp() {
        remainingSteps = -1;
    }

    private void reserve(int count) {
        if (count > items.length) {
            int capacity = Math.max(count, items.length + items.length / 2);
            items = Arrays.copyOf(items, capacity);
            glyphIds = Arrays.copyOf(glyphIds, capacity);
            next = Arrays.copyOf(next, capacity);
            previous = Arrays.copyOf(previous, capacity);
            parents = Arrays.copyOf(parents, capacity);
            sources = Arrays.copyOf(sources, capacity);
            segments = segments == null ? null : Arrays.copyOf(segments, capacity);
        }
    }

    private int union(int first, int second) {
        if (first == second) { // parts of the same glyph
            return first;
        }
        firstSources = withCapacity(firstSources, unionCount + 1);
        secondSources = withCapacity(secondSources, unionCount + 1);
        firstSources[unionCount] = first;
        secondSources[unionCount] = second;
        return end + unionCount++;
    }

    /**
     * Glyphs around a position as one lookup sees them, without those that it skips and those of other segments. They
     * are searched only as far as necessary, and only once for all subtables. The cursor has to be moved again after
     * any change.
     */
    final class Cursor {

        private GlyphFilter filter;
        private int position;
        private final Neighbors before = new Neighbors(false);
        private final Neighbors after = new Neighbors(true);

        /** Moves to a glyph, even if the filter would skip it. */
        void moveTo(int position, GlyphFilter filter) {
            this.position = position;
            this.filter = filter;
            before.reset();
            after.reset();
        }

        int glyphId() {
            return glyphIds[position];
        }

        /** Returns the ID of the glyph before the current one at a distance from 1, or -1 if there is none. */
        int glyphBefore(int distance) {
            int found = before.find(distance);
            return found == end ? -1 : glyphIds[found];
        }

        /** Returns the ID of the glyph after the current one at a distance from 1, or -1 if there is none. */
        int glyphAfter(int distance) {
            int found = after.find(distance);
            return found == end ? -1 : glyphIds[found];
        }

        /** Returns the current position for 0, or that of an existing glyph after it at a distance from 1. */
        int positionAfter(int distance) {
            return distance == 0 ? position : after.find(distance);
        }

        /**
         * Tells whether the current glyph and an existing one after it can be a part of the same input. Marks that
         * belong to different components of an earlier ligature cannot, even if they are now next to each other, unless
         * the lookup skips this ligature. HarfBuzz has the same rules.
         */
        boolean canJoin(int distance) {
            Item first = items[position];
            Item other = items[after.find(distance)];
            if (first.belongsToComponent()) {
                return first.ligature == other.ligature && first.component == other.component
                        || skipsLigature(first.ligature);
            }
            return !other.belongsToComponent() || first.ligature == other.ligature;
        }

        private boolean skipsLigature(int ligature) {
            int position = ligaturePositions[ligature];
            Item item = items[position]; // can be a part of another ligature by now
            return item != null && item.ligature == ligature && item.component == 0
                    && filter.skips(glyphIds[position]);
        }

        void replace(int glyphId) {
            if (glyphIds[position] != glyphId) {
                changes++;
                glyphIds[position] = glyphId;
            }
        }

        /**
         * Replaces the current glyph by several ones, which all stand for the same characters. If it is a ligature or
         * belongs to one, so does each of the new glyphs.
         *
         * @param sequence at least 2 glyphs
         */
        void expand(char[] sequence) {
            int added = sequence.length - 1;
            remainingAdditions -= added;
            if (remainingAdditions < 0) {
                giveUp();
            }
            if (!useSteps(sequence.length)) {
                return;
            }
            changes++;
            reserve(positionCount + added);
            Item item = items[position];
            // The existing marks follow the last output, so only it needs the original component numbers.
            // Copying the full count to every part would double it each time two parts are rejoined.
            items[position] = new Item(item.ligature, item.component, 1, item.isLaterPart);
            glyphIds[position] = sequence[0];
            boolean isLigature = item.ligature != 0 && item.component == 0;
            int last = position;
            int following = next[position];
            for (int i = 1; i <= added; i++) {
                int current = positionCount++;
                items[current] = new Item(
                        item.ligature, item.component, i == added ? item.componentCount : 1, !isLigature);
                glyphIds[current] = sequence[i];
                parents[current] = position;
                sources[current] = sources[position];
                if (segments != null) {
                    segments[current] = segments[position];
                }
                next[last] = current;
                previous[current] = last;
                last = current;
            }
            next[last] = following;
            previous[following] = last;
            size += added;
            // Marks of the ligature follow the last part.
            if (isLigature && ligaturePositions[item.ligature] == position) {
                ligaturePositions[item.ligature] = last;
            }
        }

        /**
         * Replaces the current glyph and removes the following ones that are not skipped. Skipped glyphs stay behind
         * the new one.
         *
         * @param length number of combined glyphs, at least 2
         */
        void combine(int glyphId, int length) {
            changes++;
            Item first = items[position];
            // Marks that are combined with each other or with their base do not make up a ligature with components.
            boolean hasOnlyMarks = true;
            for (int i = 1; i < length; i++) {
                hasOnlyMarks &= filter.classOf(glyphAfter(i)) == GdefTable.MARK;
            }
            int firstClass = filter.classOf(glyphIds[position]);
            boolean isMark = hasOnlyMarks && firstClass == GdefTable.MARK;
            boolean isLigature = !isMark && !(hasOnlyMarks && firstClass == GdefTable.BASE);
            int ligature = isLigature ? ++ligatureCount : 0;
            ligaturePositions = withCapacity(ligaturePositions, ligatureCount + 1);

            Item last = first;
            int lastPosition = position;
            int before = 0; // number of components before the last part
            int lastCount = first.componentCount; // number of those that the last part adds
            for (int i = 1; i < length; i++) {
                int part = after.find(i);
                if (isLigature) {
                    for (int j = next[lastPosition]; j != part; j = next[j]) {
                        items[j] = items[j].moveTo(ligature, before, lastCount);
                    }
                }
                before += lastCount;
                last = items[part];
                lastCount = last.addedComponents();
                lastPosition = part;
                remove(part);
            }
            // Glyphs that belong to the last part can follow it, if this was a ligature itself.
            if (!isMark && last.ligature != 0) {
                for (int j = next[lastPosition]; j != end && useStep(); j = next[j]) {
                    if (items[j].ligature != last.ligature || items[j].component == 0) {
                        break;
                    }
                    items[j] = items[j].moveTo(ligature, before, lastCount);
                }
            }
            if (isLigature) {
                items[position] = new Item(ligature, 0, before + lastCount, false);
                ligaturePositions[ligature] = position;
            } else {
                items[position] = new Item(first.ligature, first.component, first.componentCount, false);
            }
            glyphIds[position] = glyphId;
        }

        private void remove(int part) {
            items[part] = null;
            next[previous[part]] = next[part];
            previous[next[part]] = previous[part];
            size--;
            sources[position] = union(sources[position], sources[part]);
        }

        /** Positions in one direction that are not skipped, from the nearest one. */
        private final class Neighbors {

            private final boolean isForward;
            private int[] found = {};
            private int count;

            Neighbors(boolean isForward) {
                this.isForward = isForward;
            }

            void reset() {
                count = 0;
            }

            /**
             * Returns the end if there are not as many glyphs in the segment, or if it takes too many steps to find
             * out.
             */
            int find(int distance) {
                int[] links = isForward ? next : previous;
                while (count < distance) {
                    int last = count == 0 ? position : found[count - 1];
                    if (last == end) {
                        return end;
                    }
                    int candidate = neighbor(links, last);
                    while (candidate != end && filter.skips(glyphIds[candidate])) {
                        candidate = useStep() ? neighbor(links, candidate) : end;
                    }
                    if (count == found.length) {
                        found = Arrays.copyOf(found, Math.max(4, 2 * count));
                    }
                    found[count++] = candidate;
                }
                return found[distance - 1];
            }

            private int neighbor(int[] links, int from) {
                int to = links[from];
                return segments == null || to == end || segments[to] == segments[from] ? to : end;
            }
        }
    }
}

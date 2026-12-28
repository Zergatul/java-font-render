package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Glyphs of a run while {@link GsubSubstitution} changes them, together with a limit for the work on them.
 *
 * <p>Every glyph has a position that never changes. A ligature takes the position of its first component, and those of
 * the others are removed from a linked list. Contextual lookups can therefore remember the positions of their input
 * while nested lookups change it, and no change moves the rest of the run.
 */
final class SubstitutionBuffer {

    /**
     * Glyph and its relation to ligatures. Marks that a ligature skips stay behind it and belong to the component that
     * they followed. This matters for later lookups, see {@link Cursor#canJoin}.
     *
     * @param ligature       number of the ligature that the glyph is or belongs to, or 0 if there is none
     * @param component      number of the component that the glyph belongs to, or 0 for the ligature itself
     * @param componentCount number of components of a ligature, or 1 for any other glyph
     */
    private record Item(int glyphId, int ligature, int component, int componentCount) {

        boolean belongsToComponent() {
            return ligature != 0 && component != 0;
        }

        Item withGlyph(int glyphId) {
            return new Item(glyphId, ligature, component, componentCount);
        }

        /**
         * Moves a glyph that belongs to a component to a new ligature, of which this component became a part.
         *
         * @param before number of components in the new ligature before the part
         * @param count  number of components in the part. A glyph that did not belong to any of them follows the last.
         */
        Item moveTo(int ligature, int before, int count) {
            int component = this.component == 0 ? count : Math.min(this.component, count);
            return new Item(glyphId, ligature, before + component, 1);
        }
    }

    private final List<SubstitutedGlyph> original;
    private final Item[] items; // by position, null for those that were removed
    private int size;
    private int changes;
    private long remainingSteps;

    /** Position before the first glyph and after the last one. */
    private final int end;

    // Links between the remaining glyphs. A removed one keeps its own, so that whoever is there can still leave it.
    private final int[] next;
    private final int[] previous;

    // Positions with the characters of a glyph are chained, so that combining long ligatures does not copy them.
    private final int[] nextPart; // or the end
    private final int[] lastPart;

    // Every ligature removes a glyph, so there cannot be more than there are glyphs.
    private final int[] ligaturePositions;
    private int ligatureCount;

    /** @param maxSteps limit for the work, see {@link #useStep} */
    SubstitutionBuffer(List<SubstitutedGlyph> glyphs, long maxSteps) {
        original = glyphs;
        size = glyphs.size();
        end = size;
        remainingSteps = maxSteps;
        items = new Item[size];
        next = new int[size + 1];
        previous = new int[size + 1];
        nextPart = new int[size];
        lastPart = new int[size];
        ligaturePositions = new int[size + 1];
        for (int i = 0; i < size; i++) {
            items[i] = new Item(glyphs.get(i).glyphId(), 0, 0, 1);
            next[i] = i + 1;
            previous[i + 1] = i;
            lastPart[i] = i;
        }
        previous[0] = end;
        Arrays.fill(nextPart, end);
    }

    /** Returns the glyphs from left to right. Their characters are in the order of the text. */
    List<SubstitutedGlyph> glyphs() {
        List<SubstitutedGlyph> glyphs = new ArrayList<>(size);
        for (int position = first(); position != end; position = next[position]) {
            List<ResolvedGlyph> characters = original.get(position).characters();
            if (nextPart[position] != end) {
                characters = new ArrayList<>(characters);
                for (int part = nextPart[position]; part != end; part = nextPart[part]) {
                    characters.addAll(original.get(part).characters());
                }
                // A mark can be combined with a ligature that has a later component.
                characters.sort(Comparator.comparingInt(ResolvedGlyph::textIndex));
            }
            glyphs.add(new SubstitutedGlyph(items[position].glyphId, List.copyOf(characters)));
        }
        return List.copyOf(glyphs);
    }

    /** Returns the current number of glyphs. */
    int size() {
        return size;
    }

    /** Returns a number that differs from an earlier one if any glyph has been replaced by another one since then. */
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
        return items[position].glyphId;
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

    // Limit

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

    /**
     * Glyphs around a position as one lookup sees them, without those that it skips. They are searched only as far as
     * necessary, and only once for all subtables. The cursor has to be moved again after any change.
     */
    final class Cursor {

        private GlyphFilter filter;
        private int position;
        private final Neighbors before = new Neighbors(previous);
        private final Neighbors after = new Neighbors(next);

        /** Moves to a glyph, even if the filter would skip it. */
        void moveTo(int position, GlyphFilter filter) {
            this.position = position;
            this.filter = filter;
            before.reset();
            after.reset();
        }

        int glyphId() {
            return items[position].glyphId;
        }

        /** Returns the ID of the glyph before the current one at a distance from 1, or -1 if there is none. */
        int glyphBefore(int distance) {
            int found = before.find(distance);
            return found == end ? -1 : items[found].glyphId;
        }

        /** Returns the ID of the glyph after the current one at a distance from 1, or -1 if there is none. */
        int glyphAfter(int distance) {
            int found = after.find(distance);
            return found == end ? -1 : items[found].glyphId;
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
            Item item = items[ligaturePositions[ligature]]; // can be a part of another ligature by now
            return item != null && item.ligature == ligature && item.component == 0 && filter.skips(item.glyphId);
        }

        void replace(int glyphId) {
            if (items[position].glyphId != glyphId) {
                changes++;
            }
            items[position] = items[position].withGlyph(glyphId);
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
            int firstClass = filter.classOf(first.glyphId);
            boolean isMark = hasOnlyMarks && firstClass == GdefTable.MARK;
            boolean isLigature = !isMark && !(hasOnlyMarks && firstClass == GdefTable.BASE);
            int ligature = isLigature ? ++ligatureCount : 0;

            Item last = first;
            int lastPosition = position;
            int before = 0; // number of components before the last part
            for (int i = 1; i < length; i++) {
                int part = after.find(i);
                if (isLigature) {
                    for (int j = next[lastPosition]; j != part; j = next[j]) {
                        items[j] = items[j].moveTo(ligature, before, last.componentCount);
                    }
                }
                before += last.componentCount;
                last = items[part];
                lastPosition = part;
                remove(part);
            }
            // Glyphs that belong to the last part can follow it, if this was a ligature itself.
            if (!isMark && last.ligature != 0) {
                for (int j = next[lastPosition]; j != end && useStep(); j = next[j]) {
                    if (items[j].ligature != last.ligature || items[j].component == 0) {
                        break;
                    }
                    items[j] = items[j].moveTo(ligature, before, last.componentCount);
                }
            }
            if (isLigature) {
                items[position] = new Item(glyphId, ligature, 0, before + last.componentCount);
                ligaturePositions[ligature] = position;
            } else {
                items[position] = first.withGlyph(glyphId);
            }
        }

        private void remove(int part) {
            items[part] = null;
            next[previous[part]] = next[part];
            previous[next[part]] = previous[part];
            size--;
            nextPart[lastPart[position]] = part;
            lastPart[position] = lastPart[part];
        }

        /** Positions in one direction that are not skipped, from the nearest one. */
        private final class Neighbors {

            private final int[] links;
            private int[] found = new int[4];
            private int count;

            Neighbors(int[] links) {
                this.links = links;
            }

            void reset() {
                count = 0;
            }

            /** Returns the end if there are not as many glyphs, or if it takes too many steps to find out. */
            int find(int distance) {
                while (count < distance) {
                    int last = count == 0 ? position : found[count - 1];
                    if (last == end) {
                        return end;
                    }
                    int candidate = links[last];
                    while (candidate != end && filter.skips(items[candidate].glyphId)) {
                        candidate = useStep() ? links[candidate] : end;
                    }
                    if (count == found.length) {
                        found = Arrays.copyOf(found, 2 * count);
                    }
                    found[count++] = candidate;
                }
                return found[distance - 1];
            }
        }
    }
}

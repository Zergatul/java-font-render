package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Sequences of a character and a variation selector that a font supports, from a {@code cmap} subtable in format 14.
 *
 * <p>For each selector there can be a list of characters that keep their usual glyph, and one of characters with
 * another glyph. A character should only be in one of them. Everything is checked when the subtable is read, except for
 * the glyph IDs, which the caller has to compare with the glyph count.
 *
 * <p>Ranges of characters are not expanded. Selectors can share a list, which is then stored only once. Apart from
 * this, lists cannot overlap to describe more data than there is, which bounds the effort by the size of the subtable.
 */
final class VariationSequences {

    static final int FORMAT = 14;

    private static final int HEADER_SIZE = 10;
    private static final int RECORD_SIZE = 11;
    private static final int RANGE_SIZE = 4;
    private static final int MAPPING_SIZE = 5;

    private final int[] selectors; // in ascending order
    private final Ranges[] defaults; // for each selector, null if there are none
    private final Alternates[] alternates; // for each selector, null if there are none

    private VariationSequences(int[] selectors, Ranges[] defaults, Alternates[] alternates) {
        this.selectors = selectors;
        this.defaults = defaults;
        this.alternates = alternates;
    }

    /**
     * Reads the subtable from a reader that starts with it.
     *
     * @param data can extend beyond the end of the subtable
     */
    static VariationSequences read(FontReader data) throws FontFormatException {
        int format = data.readUInt16();
        if (format != FORMAT) {
            throw data.error(0, "expected format " + FORMAT + ", found " + format);
        }
        return new Parser(data.slice(0, data.readUInt32(), "cmap format 14 subtable")).read();
    }

    /** Tells whether the sequence is listed as one that uses the usual glyph of the character. */
    boolean isDefault(int codePoint, int selector) {
        int index = Arrays.binarySearch(selectors, selector);
        return index >= 0 && defaults[index] != null && defaults[index].contains(codePoint);
    }

    /** Returns the glyph ID listed for the sequence, which can exceed the glyph count, or 0 if there is none. */
    int alternateGlyphId(int codePoint, int selector) {
        int index = Arrays.binarySearch(selectors, selector);
        return index < 0 || alternates[index] == null ? 0 : alternates[index].find(codePoint);
    }

    /** Characters in ascending ranges that do not overlap. */
    private record Ranges(int[] starts, int[] ends) {

        boolean contains(int codePoint) {
            int index = Arrays.binarySearch(starts, codePoint);
            // Otherwise, the range before the insertion point is the only one that can contain it.
            return index >= 0 || index < -1 && codePoint <= ends[-index - 2];
        }
    }

    /** Characters in ascending order with the glyph of each. */
    private record Alternates(int[] codePoints, char[] glyphIds) {

        int find(int codePoint) {
            int index = Arrays.binarySearch(codePoints, codePoint);
            return index < 0 ? 0 : glyphIds[index];
        }
    }

    private static final class Parser {

        private final FontReader subtable;
        private final Map<Long, Ranges> rangesByOffset = new HashMap<>();
        private final Map<Long, Alternates> alternatesByOffset = new HashMap<>();
        private final TreeMap<Long, Long> listEnds = new TreeMap<>(); // start to exclusive end, including the count

        Parser(FontReader subtable) {
            this.subtable = subtable;
        }

        VariationSequences read() throws FontFormatException {
            subtable.skip(2 + 4); // format, length
            long recordCount = subtable.readUInt32();
            // Checks the count against the available data before allocating arrays.
            FontReader records = subtable.slice(HEADER_SIZE, recordCount * RECORD_SIZE, "cmap format 14 selectors");
            int count = (int) recordCount;
            int listsOffset = HEADER_SIZE + records.length();
            int[] selectors = new int[count];
            Ranges[] defaults = new Ranges[count];
            Alternates[] alternates = new Alternates[count];
            for (int i = 0; i < count; i++) {
                int recordOffset = records.position();
                int selector = readCodePoint(records);
                if (i > 0 && selector <= selectors[i - 1]) {
                    throw records.error(recordOffset, "selectors are not in ascending order");
                }
                selectors[i] = selector;
                long defaultsOffset = records.readUInt32();
                long alternatesOffset = records.readUInt32();
                for (long offset : new long[] { defaultsOffset, alternatesOffset }) {
                    if (offset != 0 && offset < listsOffset) {
                        throw records.error(recordOffset, "list offset " + offset + " overlaps the selectors");
                    }
                }
                if (defaultsOffset != 0) {
                    defaults[i] = rangesByOffset.get(defaultsOffset);
                    if (defaults[i] == null) {
                        defaults[i] = readRanges(defaultsOffset);
                        rangesByOffset.put(defaultsOffset, defaults[i]);
                    }
                }
                if (alternatesOffset != 0) {
                    alternates[i] = alternatesByOffset.get(alternatesOffset);
                    if (alternates[i] == null) {
                        alternates[i] = readAlternates(alternatesOffset);
                        alternatesByOffset.put(alternatesOffset, alternates[i]);
                    }
                }
            }
            return new VariationSequences(selectors, defaults, alternates);
        }

        private Ranges readRanges(long offset) throws FontFormatException {
            FontReader ranges = openList(offset, RANGE_SIZE, "cmap format 14 default ranges");
            int count = ranges.length() / RANGE_SIZE;
            int[] starts = new int[count];
            int[] ends = new int[count];
            for (int i = 0; i < count; i++) {
                int rangeOffset = ranges.position();
                int start = readCodePoint(ranges);
                int end = start + ranges.readUInt8();
                if (i > 0 && start <= ends[i - 1]) {
                    throw ranges.error(rangeOffset, "range " + i + " is not sorted or overlaps the previous one");
                }
                if (end > Character.MAX_CODE_POINT
                        || start < Character.MIN_SURROGATE && end >= Character.MIN_SURROGATE) {
                    throw ranges.error(rangeOffset, String.format(
                            "range from 0x%04X to 0x%04X contains values that are not characters", start, end));
                }
                starts[i] = start;
                ends[i] = end;
            }
            return new Ranges(starts, ends);
        }

        private Alternates readAlternates(long offset) throws FontFormatException {
            FontReader mappings = openList(offset, MAPPING_SIZE, "cmap format 14 mappings");
            int count = mappings.length() / MAPPING_SIZE;
            int[] codePoints = new int[count];
            char[] glyphIds = new char[count];
            for (int i = 0; i < count; i++) {
                int mappingOffset = mappings.position();
                int codePoint = readCodePoint(mappings);
                if (i > 0 && codePoint <= codePoints[i - 1]) {
                    throw mappings.error(mappingOffset, "characters are not in ascending order");
                }
                codePoints[i] = codePoint;
                glyphIds[i] = (char) mappings.readUInt16();
            }
            return new Alternates(codePoints, glyphIds);
        }

        /** Opens the elements of a list, which follow their count. */
        private FontReader openList(long offset, int elementSize, String name) throws FontFormatException {
            FontReader list = subtable.sliceFrom(offset, name);
            long size = list.readUInt32() * elementSize;
            FontReader elements = list.readSlice(size, name);
            // Shared lists of the same type have already been handled by the offset caches. The other lists
            // are disjoint, so only the last one starting before this end can reach into the new list.
            long end = offset + list.position();
            var previous = listEnds.lowerEntry(end);
            if (previous != null && previous.getValue() > offset) {
                throw subtable.error("lists of different selectors overlap");
            }
            listEnds.put(offset, end);
            return elements;
        }

        private static int readCodePoint(FontReader reader) throws FontFormatException {
            int offset = reader.position();
            int codePoint = reader.readUInt24();
            if (codePoint > Character.MAX_CODE_POINT
                    || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                throw reader.error(offset, String.format("0x%04X is not a Unicode character", codePoint));
            }
            return codePoint;
        }
    }
}

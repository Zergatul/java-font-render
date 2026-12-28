package com.zergatul.font.ttf;

import java.util.Comparator;
import java.util.Optional;

/**
 * Mapping from Unicode code points to glyph IDs, backed by a single subtable in format 4 or 12, and an optional one in
 * format 14 for variation sequences.
 *
 * <p>Only subtables with a Unicode encoding are considered. Format 12 is preferred because it can cover all planes.
 * Within a format, prefer matching encoding IDs, then Windows, then higher encoding IDs, then file order.
 * If the chosen subtable is malformed, reading fails instead of falling back to another one.
 *
 * <p>Ranges that would make a lookup ambiguous or read outside of the subtable are an error. Mappings to glyphs that
 * do not exist, and mappings of values that are not Unicode characters, are kept but never returned.
 *
 * <p>If the subtable for variation sequences is malformed, the font counts as supporting none. This does not affect the
 * mapping of single characters.
 */
final class CmapTable {

    static final String TAG = "cmap";

    private static final int HEADER_SIZE = 4;
    private static final int ENCODING_RECORD_SIZE = 8;

    private static final int PLATFORM_UNICODE = 0;
    private static final int PLATFORM_WINDOWS = 3;
    private static final int ENCODING_VARIATIONS = 5; // of the Unicode platform

    private static final int FORMAT_SEGMENTS = 4;
    private static final int FORMAT_GROUPS = 12;

    /** The greatest is the best. Higher encoding IDs of both platforms denote newer or larger Unicode repertoires. */
    private static final Comparator<Subtable> PREFERENCE = Comparator
            .comparingInt(Subtable::format)
            .thenComparing(Subtable::matchesRepertoire)
            .thenComparingInt(Subtable::platformId)
            .thenComparingInt(Subtable::encodingId);

    private final Mapping mapping;
    private final Optional<VariationSequences> variations;
    private final int numGlyphs;

    private CmapTable(Mapping mapping, Optional<VariationSequences> variations, int numGlyphs) {
        this.mapping = mapping;
        this.variations = variations;
        this.numGlyphs = numGlyphs;
    }

    /** Reads the table from a reader positioned at its start. */
    static CmapTable read(FontReader table, MaxpTable maxp) throws FontFormatException {
        Subtable subtable = selectSubtable(table);
        FontReader header = table.slice(subtable.offset, table.length() - subtable.offset, "cmap subtable header");
        header.skip(2); // format
        Mapping mapping;
        if (subtable.format == FORMAT_GROUPS) {
            header.skip(2); // reserved
            mapping = GroupMapping.read(table.slice(subtable.offset, header.readUInt32(), "cmap format 12 subtable"));
        } else {
            mapping = SegmentMapping.read(table.slice(subtable.offset, header.readUInt16(), "cmap format 4 subtable"));
        }
        return new CmapTable(mapping, readVariations(table), maxp.numGlyphs());
    }

    /**
     * Returns the glyph ID of a Unicode code point, always less than the glyph count of the font.
     * The result is 0 (.notdef) if the font does not map the code point, or if it is a surrogate or out of range.
     */
    int glyphId(int codePoint) {
        if (!Character.isValidCodePoint(codePoint)
                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
            return 0;
        }
        long glyphId = mapping.find(codePoint);
        return glyphId < numGlyphs ? (int) glyphId : 0;
    }

    /**
     * Returns the glyph of a character that is followed by a variation selector, see {@link VariationGlyph}.
     *
     * <p>A sequence that is listed without a usable glyph is not supported. If a font lists it both with the usual
     * glyph and with another one, the usual glyph is used.
     */
    VariationGlyph variation(int codePoint, int selector) {
        int glyphId = glyphId(codePoint);
        if (Variation.isSelector(selector) && variations.isPresent()) {
            if (glyphId != 0 && variations.get().isDefault(codePoint, selector)) {
                return new VariationGlyph(Variation.Support.DEFAULT, glyphId);
            }
            int alternate = variations.get().alternateGlyphId(codePoint, selector);
            if (alternate != 0 && alternate < numGlyphs) {
                return new VariationGlyph(Variation.Support.ALTERNATE, alternate);
            }
        }
        return new VariationGlyph(Variation.Support.UNSUPPORTED, glyphId);
    }

    /** Reads the first subtable for variation sequences, or returns empty if there is none or it is malformed. */
    private static Optional<VariationSequences> readVariations(FontReader table) {
        try {
            int count = table.slice(2, 2, "number of cmap encoding records").readUInt16();
            FontReader records = table.slice(
                    HEADER_SIZE, (long) count * ENCODING_RECORD_SIZE, "cmap encoding records");
            for (int i = 0; i < count; i++) {
                int platformId = records.readUInt16();
                int encodingId = records.readUInt16();
                long offset = records.readUInt32();
                if (platformId == PLATFORM_UNICODE && encodingId == ENCODING_VARIATIONS) {
                    return offset < HEADER_SIZE + records.length()
                            ? Optional.empty()
                            : Optional.of(VariationSequences.read(table.sliceFrom(offset, "cmap format 14 header")));
                }
            }
        } catch (FontFormatException _) {
            // Characters are still usable without it.
        }
        return Optional.empty();
    }

    private static Subtable selectSubtable(FontReader table) throws FontFormatException {
        int version = table.readUInt16();
        if (version != 0) {
            throw table.error(0, "unsupported version " + version);
        }
        int count = table.readUInt16();
        FontReader records = table.slice(HEADER_SIZE, (long) count * ENCODING_RECORD_SIZE, "cmap encoding records");
        Subtable best = null;
        for (int i = 0; i < count; i++) {
            int recordOffset = records.position();
            int platformId = records.readUInt16();
            int encodingId = records.readUInt16();
            long offset = records.readUInt32();
            if (!isUnicode(platformId, encodingId)) {
                continue;
            }
            if (offset < HEADER_SIZE + records.length()) {
                throw records.error(recordOffset, "subtable offset " + offset + " overlaps the encoding records");
            }
            int format = table.slice(offset, 2, "format of cmap subtable " + i).readUInt16();
            if (format != FORMAT_SEGMENTS && format != FORMAT_GROUPS) {
                continue;
            }
            Subtable subtable = new Subtable(platformId, encodingId, format, offset);
            if (best == null || PREFERENCE.compare(subtable, best) > 0) {
                best = subtable;
            }
        }
        if (best == null) {
            throw table.error("no Unicode subtable in format 4 or 12 among " + count + " encoding records");
        }
        return best;
    }

    private static boolean isUnicode(int platformId, int encodingId) {
        return switch (platformId) {
            // 5 is for variation sequences, see readVariations, and 6 is for many-to-one mappings of last resort fonts.
            case PLATFORM_UNICODE -> encodingId <= 4;
            // 0 is for symbol fonts, which use private codes instead of Unicode.
            case PLATFORM_WINDOWS -> encodingId == 1 || encodingId == 10;
            default -> false;
        };
    }

    /**
     * Returns the index of the first range that ends at or after the code point, or the array length if there is none.
     *
     * @param endCodes unsigned values in ascending order
     */
    private static int findRange(int[] endCodes, int codePoint) {
        int low = 0;
        int high = endCodes.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (Integer.compareUnsigned(endCodes[middle], codePoint) < 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private record Subtable(int platformId, int encodingId, int format, long offset) {

        // Accept mislabeled records when no better record of the same format exists.
        boolean matchesRepertoire() {
            boolean fullUnicode = platformId == PLATFORM_WINDOWS ? encodingId == 10 : encodingId == 4;
            return fullUnicode == (format == FORMAT_GROUPS);
        }
    }

    private interface Mapping {

        /** Returns the glyph ID as specified by the subtable, which can exceed the glyph count, or 0 if unmapped. */
        long find(int codePoint);
    }

    /** Format 4: segments of the Basic Multilingual Plane. */
    private static final class SegmentMapping implements Mapping {

        private static final int END_CODES_OFFSET = 14;
        private static final int TERMINATOR = 0xFFFF;

        private final int[] endCodes;
        private final int[] startCodes;
        private final int[] idDeltas;
        private final int[] glyphIndexes; // position of the first glyph of a segment in glyphIds, -1 if not used
        private final char[] glyphIds;

        private SegmentMapping(
                int[] endCodes, int[] startCodes, int[] idDeltas, int[] glyphIndexes, char[] glyphIds) {
            this.endCodes = endCodes;
            this.startCodes = startCodes;
            this.idDeltas = idDeltas;
            this.glyphIndexes = glyphIndexes;
            this.glyphIds = glyphIds;
        }

        static SegmentMapping read(FontReader subtable) throws FontFormatException {
            subtable.skip(3 * 2); // format, length, language
            int segCountX2 = subtable.readUInt16();
            if (segCountX2 == 0 || segCountX2 % 2 != 0) {
                throw subtable.error(6, "segCountX2 must be positive and even, found " + segCountX2);
            }
            int segCount = segCountX2 / 2;
            subtable.skip(3 * 2); // searchRange, entrySelector and rangeShift are derived from segCountX2.
            int[] endCodes = readUInt16Array(subtable, segCount);
            subtable.skip(2); // reservedPad
            int[] startCodes = readUInt16Array(subtable, segCount);
            int[] idDeltas = readUInt16Array(subtable, segCount); // The sign is irrelevant modulo 65536.
            int rangeOffsetsOffset = subtable.position();
            int[] idRangeOffsets = readUInt16Array(subtable, segCount);
            char[] glyphIds = new char[subtable.remaining() / 2];
            for (int i = 0; i < glyphIds.length; i++) {
                glyphIds[i] = (char) subtable.readUInt16();
            }

            checkSegments(subtable, startCodes, endCodes);
            int[] glyphIndexes = new int[segCount];
            for (int i = 0; i < segCount; i++) {
                int rangeOffset = idRangeOffsets[i];
                // The offset is relative to its own position in idRangeOffset, which glyphIdArray directly follows.
                int glyphIndex = rangeOffset / 2 - (segCount - i);
                if (rangeOffset == 0) {
                    glyphIndexes[i] = -1;
                } else if (rangeOffset % 2 == 0
                        && glyphIndex >= 0 && glyphIndex + endCodes[i] - startCodes[i] < glyphIds.length) {
                    glyphIndexes[i] = glyphIndex;
                } else if (i == segCount - 1) {
                    // Some fonts have a meaningless offset, such as 0xFFFF, in the terminator. Leave it unmapped.
                    glyphIndexes[i] = -1;
                    idDeltas[i] = 1;
                } else {
                    throw subtable.error(rangeOffsetsOffset + i * 2,
                            "idRangeOffset " + rangeOffset + " of segment " + i + " points outside of glyphIdArray");
                }
            }
            return new SegmentMapping(endCodes, startCodes, idDeltas, glyphIndexes, glyphIds);
        }

        /** Overlapping segments are accepted, because the first one that ends at or after a code always applies. */
        private static void checkSegments(FontReader subtable, int[] startCodes, int[] endCodes)
                throws FontFormatException {
            int last = endCodes.length - 1;
            for (int i = 0; i <= last; i++) {
                if (i > 0 && endCodes[i] < endCodes[i - 1]) {
                    throw subtable.error(END_CODES_OFFSET + i * 2, "segment " + i + " is not sorted by endCode");
                }
                if (startCodes[i] > endCodes[i]) {
                    throw subtable.error(END_CODES_OFFSET + i * 2, String.format(
                            "segment %d ends at 0x%04X before its start 0x%04X", i, endCodes[i], startCodes[i]));
                }
            }
            if (startCodes[last] != TERMINATOR || endCodes[last] != TERMINATOR) {
                throw subtable.error(END_CODES_OFFSET + last * 2, String.format(
                        "the last segment must be 0xFFFF-0xFFFF, found 0x%04X-0x%04X",
                        startCodes[last], endCodes[last]));
            }
        }

        private static int[] readUInt16Array(FontReader reader, int count) throws FontFormatException {
            int[] values = new int[count];
            for (int i = 0; i < count; i++) {
                values[i] = reader.readUInt16();
            }
            return values;
        }

        @Override
        public long find(int codePoint) {
            int segment = findRange(endCodes, codePoint);
            if (segment == endCodes.length || codePoint < startCodes[segment]) {
                return 0;
            }
            int value = codePoint;
            if (glyphIndexes[segment] >= 0) {
                value = glyphIds[glyphIndexes[segment] + codePoint - startCodes[segment]];
                if (value == 0) {
                    return 0; // The delta does not apply to missing glyphs.
                }
            }
            return (value + idDeltas[segment]) & 0xFFFF;
        }
    }

    /** Format 12: groups of consecutive codes mapped to consecutive glyphs. All values are unsigned 32-bit. */
    private static final class GroupMapping implements Mapping {

        private static final int GROUPS_OFFSET = 16;
        private static final int GROUP_SIZE = 12;

        private final int[] endCodes;
        private final int[] startCodes;
        private final int[] startGlyphIds;

        private GroupMapping(int[] endCodes, int[] startCodes, int[] startGlyphIds) {
            this.endCodes = endCodes;
            this.startCodes = startCodes;
            this.startGlyphIds = startGlyphIds;
        }

        static GroupMapping read(FontReader subtable) throws FontFormatException {
            subtable.skip(2 * 2 + 2 * 4); // format, reserved, length, language
            long numGroups = subtable.readUInt32();
            // Checks the count against the available data before allocating arrays.
            FontReader groups = subtable.slice(GROUPS_OFFSET, numGroups * GROUP_SIZE, "cmap format 12 groups");
            int count = (int) numGroups;
            int[] endCodes = new int[count];
            int[] startCodes = new int[count];
            int[] startGlyphIds = new int[count];
            long previousEnd = -1;
            for (int i = 0; i < count; i++) {
                int groupOffset = groups.position();
                long start = groups.readUInt32();
                long end = groups.readUInt32();
                if (start <= previousEnd) {
                    throw groups.error(groupOffset, "group " + i + " is not sorted or overlaps the previous one");
                }
                if (start > end) {
                    throw groups.error(groupOffset, String.format(
                            "group %d ends at 0x%04X before its start 0x%04X", i, end, start));
                }
                startCodes[i] = (int) start;
                endCodes[i] = (int) end;
                startGlyphIds[i] = groups.readInt32();
                previousEnd = end;
            }
            return new GroupMapping(endCodes, startCodes, startGlyphIds);
        }

        @Override
        public long find(int codePoint) {
            int group = findRange(endCodes, codePoint);
            if (group == endCodes.length || Integer.compareUnsigned(codePoint, startCodes[group]) < 0) {
                return 0;
            }
            // The sum does not wrap, so a huge starting glyph ID cannot turn into a valid one.
            return Integer.toUnsignedLong(startGlyphIds[group]) + (codePoint - startCodes[group]);
        }
    }
}

package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Coverage table of OpenType Layout. It lists the glyphs that a lookup subtable applies to and numbers them from 0 in
 * the order of their IDs.
 *
 * <p>Glyphs that are not sorted, repeated glyphs and numbers that are not consecutive are an error, because a lookup
 * would be ambiguous. Glyph IDs are not checked against the glyph count, because those that do not exist are never
 * looked up. Ranges are stored without expanding them to individual glyphs.
 */
sealed interface CoverageTable {

    /** Stands for the index of a glyph that is not covered. */
    int NOT_COVERED = -1;

    /** Reads the table from a reader positioned at its start. The reader can extend beyond the end of the table. */
    static CoverageTable read(FontReader table) throws FontFormatException {
        int format = table.readUInt16();
        return switch (format) {
            case 1 -> GlyphList.read(table);
            case 2 -> Ranges.read(table);
            default -> throw table.error(0, "unsupported coverage format " + format);
        };
    }

    /**
     * Returns the coverage index of a glyph, which is less than {@link #size()}, or {@link #NOT_COVERED}. Values that
     * are not glyph IDs are not covered.
     */
    int index(int glyphId);

    /** Returns the number of covered glyphs, from 0 to 65536. */
    int size();

    /** Format 1: single glyphs in ascending order. */
    record GlyphList(char[] glyphIds) implements CoverageTable {

        private static GlyphList read(FontReader table) throws FontFormatException {
            int count = table.readUInt16();
            FontReader reader = table.readSlice(count * 2L, "coverage glyphs");
            char[] glyphIds = new char[count];
            for (int i = 0; i < count; i++) {
                int offset = reader.position();
                glyphIds[i] = (char) reader.readUInt16();
                if (i > 0 && glyphIds[i] <= glyphIds[i - 1]) {
                    throw reader.error(offset, "glyph " + (int) glyphIds[i] + " at index " + i
                            + " is not greater than the previous glyph " + (int) glyphIds[i - 1]);
                }
            }
            return new GlyphList(glyphIds);
        }

        @Override
        public int index(int glyphId) {
            if (glyphId < 0 || glyphId > 0xFFFF) {
                return NOT_COVERED;
            }
            int index = Arrays.binarySearch(glyphIds, (char) glyphId);
            return index >= 0 ? index : NOT_COVERED;
        }

        @Override
        public int size() {
            return glyphIds.length;
        }
    }

    /** Format 2: ranges of glyphs, whose values are the coverage indexes of their first glyphs. */
    record Ranges(GlyphRanges ranges, int size) implements CoverageTable {

        private static Ranges read(FontReader table) throws FontFormatException {
            GlyphRanges ranges = GlyphRanges.read(table);
            int size = 0; // ranges are distinct, so it cannot exceed the number of glyph IDs
            for (int i = 0; i < ranges.count(); i++) {
                if (ranges.values()[i] != size) {
                    throw table.error("coverage range " + i + " starts at index " + (int) ranges.values()[i]
                            + " instead of " + size);
                }
                size += ranges.ends()[i] - ranges.starts()[i] + 1;
            }
            return new Ranges(ranges, size);
        }

        @Override
        public int index(int glyphId) {
            int range = ranges.find(glyphId);
            return range < 0 ? NOT_COVERED : ranges.values()[range] + glyphId - ranges.starts()[range];
        }
    }
}

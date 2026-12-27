package com.zergatul.font.ttf;

/**
 * Sorted, distinct ranges of glyph IDs with a 16-bit value each. Coverage and class definition tables of OpenType
 * Layout share this representation, but the value has a different meaning in each.
 *
 * @param starts first glyph ID of each range
 * @param ends   last glyph ID of each range, inclusive
 */
record GlyphRanges(char[] starts, char[] ends, char[] values) {

    private static final int RECORD_SIZE = 6;

    /** Reads a 16-bit number of ranges and their records from the current position. */
    static GlyphRanges read(FontReader table) throws FontFormatException {
        int count = table.readUInt16();
        // Checks the count against the available data before allocating arrays.
        FontReader records = table.readSlice((long) count * RECORD_SIZE, "glyph ranges");
        char[] starts = new char[count];
        char[] ends = new char[count];
        char[] values = new char[count];
        for (int i = 0; i < count; i++) {
            int offset = records.position();
            starts[i] = (char) records.readUInt16();
            ends[i] = (char) records.readUInt16();
            values[i] = (char) records.readUInt16();
            if (starts[i] > ends[i]) {
                throw records.error(offset, "range " + i + " ends at glyph " + (int) ends[i]
                        + " before its start " + (int) starts[i]);
            }
            if (i > 0 && starts[i] <= ends[i - 1]) {
                throw records.error(offset, "range " + i + " is not sorted or overlaps the previous one");
            }
        }
        return new GlyphRanges(starts, ends, values);
    }

    int count() {
        return starts.length;
    }

    /** Returns the index of the range that contains the glyph, or -1 if there is none. Accepts any value. */
    int find(int glyphId) {
        int low = 0;
        int high = starts.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (glyphId < starts[middle]) {
                high = middle - 1;
            } else if (glyphId > ends[middle]) {
                low = middle + 1;
            } else {
                return middle;
            }
        }
        return -1;
    }
}

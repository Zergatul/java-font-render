package com.zergatul.font.ttf;

import java.util.Arrays;

/** Assignment of glyphs to the font dictionaries of a CFF font of either version. All of it is checked up front. */
final class FdSelect {

    private final char[] fontDicts; // one for each glyph

    private FdSelect(char[] fontDicts) {
        this.fontDicts = fontDicts;
    }

    /**
     * Reads the assignment from a reader positioned at its start, which can extend beyond it.
     *
     * @param cff2 whether format 4 is allowed, which version 1 does not have
     */
    static FdSelect read(FontReader reader, int numGlyphs, int fontDictCount, boolean cff2)
            throws FontFormatException {
        int format = reader.readUInt8();
        char[] fontDicts = new char[numGlyphs];
        if (format == 0) {
            FontReader list = reader.readSlice(numGlyphs, "FDSelect");
            for (int i = 0; i < numGlyphs; i++) {
                fontDicts[i] = (char) list.readUInt8();
            }
        } else if (format == 3 || format == 4 && cff2) {
            readRanges(reader, format == 4, fontDicts);
        } else {
            throw reader.error(0, "unsupported format " + format);
        }
        for (int i = 0; i < numGlyphs; i++) {
            if (fontDicts[i] >= fontDictCount) {
                throw reader.error("glyph " + i + " uses font dictionary " + (int) fontDicts[i]
                        + ", but there are " + fontDictCount);
            }
        }
        return new FdSelect(fontDicts);
    }

    /** Ranges cannot be empty, so there are never more of them than glyphs, whatever their number claims. */
    private static void readRanges(FontReader reader, boolean wide, char[] fontDicts) throws FontFormatException {
        int numGlyphs = fontDicts.length;
        int position = reader.position();
        long count = readNumber(reader, wide);
        if (count == 0) {
            throw reader.error(position, "has no ranges");
        }
        position = reader.position();
        long start = readNumber(reader, wide);
        if (start != 0) {
            throw reader.error(position, "first range must start at glyph 0, but it starts at " + start);
        }
        for (long i = 0; i < count; i++) {
            int index = wide ? reader.readUInt16() : reader.readUInt8();
            position = reader.position();
            long end = readNumber(reader, wide); // start of the next range, or the number of glyphs after the last one
            if (end <= start || end > numGlyphs) {
                throw reader.error(position, "range " + i + " from glyph " + start + " has invalid end " + end
                        + ", there are " + numGlyphs + " glyphs");
            }
            Arrays.fill(fontDicts, (int) start, (int) end, (char) index);
            start = end;
        }
        if (start != numGlyphs) {
            throw reader.error("ranges end at glyph " + start + ", but there are " + numGlyphs + " glyphs");
        }
    }

    private static long readNumber(FontReader reader, boolean wide) throws FontFormatException {
        return wide ? reader.readUInt32() : reader.readUInt16();
    }

    /** Returns the index of the font dictionary of a glyph. */
    int get(int glyphId) {
        return fontDicts[glyphId];
    }
}

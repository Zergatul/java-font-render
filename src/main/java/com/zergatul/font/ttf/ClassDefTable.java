package com.zergatul.font.ttf;

/**
 * Class definition table of OpenType Layout. It divides glyphs into numbered classes, where class 0 contains all glyphs
 * that the table does not mention.
 *
 * <p>Ranges that are not sorted or overlap are an error. Neither glyph IDs nor classes are checked against the limits
 * of the font or lookup that uses them. Ranges are stored without expanding them to individual glyphs.
 */
sealed interface ClassDefTable {

    /** Reads the table from a reader positioned at its start. The reader can extend beyond the end of the table. */
    static ClassDefTable read(FontReader table) throws FontFormatException {
        int format = table.readUInt16();
        return switch (format) {
            case 1 -> ClassArray.read(table);
            case 2 -> new Ranges(GlyphRanges.read(table));
            default -> throw table.error(0, "unsupported class definition format " + format);
        };
    }

    /** Returns the class of a glyph from 0 to 65535. Values that are not glyph IDs are in class 0. */
    int classOf(int glyphId);

    /** Format 1: one class for each of several consecutive glyphs. */
    record ClassArray(int firstGlyphId, char[] classes) implements ClassDefTable {

        private static ClassArray read(FontReader table) throws FontFormatException {
            int firstGlyphId = table.readUInt16();
            int count = table.readUInt16();
            if (firstGlyphId + count > 0x10000) {
                throw table.error(2, count + " classes from glyph " + firstGlyphId + " exceed the range of glyph IDs");
            }
            FontReader reader = table.readSlice(count * 2L, "glyph classes");
            char[] classes = new char[count];
            for (int i = 0; i < count; i++) {
                classes[i] = (char) reader.readUInt16();
            }
            return new ClassArray(firstGlyphId, classes);
        }

        @Override
        public int classOf(int glyphId) {
            // The difference cannot be mistaken for an index, even if it wraps around.
            int index = glyphId - firstGlyphId;
            return index >= 0 && index < classes.length ? classes[index] : 0;
        }
    }

    /** Format 2: ranges of glyphs in the same class. */
    record Ranges(GlyphRanges ranges) implements ClassDefTable {

        @Override
        public int classOf(int glyphId) {
            int range = ranges.find(glyphId);
            return range < 0 ? 0 : ranges.values()[range];
        }
    }
}

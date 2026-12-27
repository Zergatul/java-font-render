package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Location of every glyph description in the {@code glyf} table.
 * Offsets are in bytes relative to the start of {@code glyf}, whichever format the font stores them in.
 */
final class LocaTable {

    static final String TAG = "loca";

    private static final int FORMAT_SHORT = 0;

    private final int[] offsets; // one more than there are glyphs, in ascending order

    private LocaTable(int[] offsets) {
        this.offsets = offsets;
    }

    /**
     * Reads the table from a reader positioned at its start.
     *
     * @param glyfLength length of the {@code glyf} table, which all offsets must fit into
     */
    static LocaTable read(FontReader table, HeadTable head, MaxpTable maxp, int glyfLength)
            throws FontFormatException {
        boolean isShort = head.indexToLocFormat() == FORMAT_SHORT;
        int[] offsets = new int[maxp.numGlyphs() + 1];
        int previous = 0;
        for (int i = 0; i < offsets.length; i++) {
            int position = table.position();
            long offset = isShort ? table.readUInt16() * 2L : table.readUInt32();
            if (offset < previous) {
                throw table.error(position, "glyph offset " + offset + " at index " + i
                        + " is less than the previous offset " + previous);
            }
            if (offset > glyfLength) {
                throw table.error(position, "glyph offset " + offset + " at index " + i
                        + " exceeds the length " + glyfLength + " of table 'glyf'");
            }
            previous = (int) offset;
            offsets[i] = previous;
        }
        return new LocaTable(offsets);
    }

    int numGlyphs() {
        return offsets.length - 1;
    }

    /**
     * Returns the offset of a glyph description. It can be the end of {@code glyf} if the glyph is empty.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    int offset(int glyphId) {
        return offsets[Objects.checkIndex(glyphId, numGlyphs())];
    }

    /**
     * Returns the length of a glyph description including any padding, or 0 if the glyph is empty.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    int length(int glyphId) {
        int offset = offset(glyphId);
        return offsets[glyphId + 1] - offset;
    }
}

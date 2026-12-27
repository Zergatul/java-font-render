package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class LocaTableTest {

    private static final int SHORT = 0;
    private static final int LONG = 1;

    @Test
    void shortOffsetsAreUnsignedAndDoubled() throws IOException {
        LocaTable table = read(SHORT, 131070, 0, 10, 0x8000, 0xFFFF);
        assertEquals(3, table.numGlyphs());
        assertGlyph(table, 0, 0, 20);
        assertGlyph(table, 1, 20, 65516);
        assertGlyph(table, 2, 65536, 65534);
    }

    @Test
    void longOffsetsAreStoredAsIs() throws IOException {
        LocaTable table = read(LONG, 200001, 0, 13, 70000, 200001);
        assertEquals(3, table.numGlyphs());
        assertGlyph(table, 0, 0, 13);
        assertGlyph(table, 1, 13, 69987);
        assertGlyph(table, 2, 70000, 130001);
    }

    @ParameterizedTest
    @ValueSource(ints = { SHORT, LONG })
    void equalOffsetsDenoteEmptyGlyphs(int format) throws IOException {
        int scale = format == SHORT ? 2 : 1;
        LocaTable table = read(format, 12 * scale, 0, 0, 12, 12, 12);
        assertGlyph(table, 0, 0, 0);
        assertGlyph(table, 1, 0, 12 * scale);
        assertGlyph(table, 2, 12 * scale, 0);
        assertGlyph(table, 3, 12 * scale, 0);
    }

    @Test
    void acceptsEmptyGlyfTable() throws IOException {
        assertGlyph(read(SHORT, 0, 0, 0), 0, 0, 0);
    }

    @Test
    void glyphDataNeedNotCoverTheWholeGlyfTable() throws IOException {
        assertGlyph(read(LONG, 100, 4, 20), 0, 4, 16);
    }

    @Test
    void readsMaximumGlyphCount() throws IOException {
        int[] offsets = new int[65536];
        offsets[65535] = 1;
        assertGlyph(read(SHORT, 2, offsets), 65534, 0, 2);
    }

    @Test
    void ignoresDataAfterOffsets() throws IOException {
        LocaTable table = read(bytes(SHORT, 0, 6, 1), SHORT, 1, 12);
        assertEquals(1, table.numGlyphs());
        assertGlyph(table, 0, 0, 12);
    }

    @Test
    void rejectsDescendingOffsets() {
        assertError("font file, offset 4: glyph offset 18 at index 2 is less than the previous offset 20",
                SHORT, 100, 0, 10, 9);
        assertError("font file, offset 8: glyph offset 9 at index 2 is less than the previous offset 10",
                LONG, 100, 0, 10, 9, 20);
    }

    @Test
    void rejectsOffsetsOutsideOfGlyf() {
        assertError("font file, offset 2: glyph offset 20 at index 1 exceeds the length 19 of table 'glyf'",
                SHORT, 19, 0, 10);
        assertError("font file, offset 4: glyph offset 20 at index 1 exceeds the length 19 of table 'glyf'",
                LONG, 19, 0, 20);
        assertError("font file, offset 4: glyph offset 4294967295 at index 1 exceeds the length 19 of table 'glyf'",
                LONG, 19, 0, -1);
    }

    @ParameterizedTest
    @ValueSource(ints = { SHORT, LONG })
    void rejectsEveryTruncatedLength(int format) {
        // Includes the length that only lacks the extra offset after the last glyph.
        byte[] table = bytes(format, 0, 2, 4);
        for (int length = 0; length < table.length; length++) {
            byte[] truncated = Arrays.copyOf(table, length);
            assertThrows(FontFormatException.class, () -> read(truncated, format, 2, 8), "length " + length);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 2, 65535, Integer.MAX_VALUE, Integer.MIN_VALUE })
    void rejectsUnknownGlyph(int glyphId) throws IOException {
        LocaTable table = read(LONG, 20, 0, 10, 20);
        assertThrows(IndexOutOfBoundsException.class, () -> table.offset(glyphId));
        assertThrows(IndexOutOfBoundsException.class, () -> table.length(glyphId));
    }

    private static void assertGlyph(LocaTable table, int glyphId, int offset, int length) {
        assertEquals(offset, table.offset(glyphId), "offset of glyph " + glyphId);
        assertEquals(length, table.length(glyphId), "length of glyph " + glyphId);
    }

    private static void assertError(String expected, int format, int glyfLength, int... offsets) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(format, glyfLength, offsets));
        assertEquals(expected, e.getMessage());
    }

    private static byte[] bytes(int format, int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * (format == SHORT ? 2 : 4));
        for (int value : values) {
            if (format == SHORT) {
                buffer.putShort((short) value);
            } else {
                buffer.putInt(value);
            }
        }
        return buffer.array();
    }

    /** Reads a table with the given values as stored in the font. */
    static LocaTable read(int format, int glyfLength, int... offsets) throws FontFormatException {
        return read(bytes(format, offsets), format, offsets.length - 1, glyfLength);
    }

    private static LocaTable read(byte[] table, int format, int numGlyphs, int glyfLength)
            throws FontFormatException {
        HeadTable head = HeadTable.read(new FontReader(
                HeadTableTest.validTable().putShort(50, (short) format).array()));
        return LocaTable.read(new FontReader(table), head, new MaxpTable(numGlyphs), glyfLength);
    }
}

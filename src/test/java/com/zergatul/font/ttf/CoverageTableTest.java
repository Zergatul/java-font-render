package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CoverageTableTest {

    @Test
    void numbersListedGlyphs() throws FontFormatException {
        CoverageTable table = read(1, 5, 0, 7, 0x7FFF, 0x8000, 0xFFFF);
        assertEquals(5, table.size());
        assertIndexes(table, 0, 0, 1, -1, 6, -1, 7, 1, 8, -1, 0x7FFF, 2, 0x8000, 3, 0x8001, -1, 0xFFFE, -1, 0xFFFF, 4);
    }

    @Test
    void numbersGlyphsOfRanges() throws FontFormatException {
        CoverageTable table = read(2, 4, 3, 5, 0, 6, 6, 3, 0x7FFE, 0x8001, 4, 0xFFFF, 0xFFFF, 8);
        assertEquals(9, table.size());
        assertIndexes(table, 0, -1, 2, -1, 3, 0, 4, 1, 5, 2, 6, 3, 7, -1,
                0x7FFD, -1, 0x7FFE, 4, 0x8000, 6, 0x8001, 7, 0x8002, -1, 0xFFFE, -1, 0xFFFF, 8);
    }

    @Test
    void rangeCanCoverAllGlyphs() throws FontFormatException {
        CoverageTable table = read(2, 1, 0, 0xFFFF, 0);
        assertEquals(0x10000, table.size());
        assertIndexes(table, 0, 0, 0x8000, 0x8000, 0xFFFF, 0xFFFF);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2 })
    void canBeEmpty(int format) throws FontFormatException {
        CoverageTable table = read(format, 0);
        assertEquals(0, table.size());
        assertIndexes(table, 0, -1, 0xFFFF, -1);
    }

    @Test
    void valuesThatAreNotGlyphIdsAreNotCovered() throws FontFormatException {
        for (CoverageTable table : new CoverageTable[] { read(1, 2, 0, 0xFFFF), read(2, 1, 0, 0xFFFF, 0) }) {
            for (int value : new int[] { -1, 0x10000, 0x1FFFF, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
                assertEquals(CoverageTable.NOT_COVERED, table.index(value));
            }
        }
    }

    @Test
    void rejectsGlyphsThatAreNotAscending() {
        assertError("coverage glyphs, offset 4: glyph 6 at index 2 is not greater than the previous glyph 7",
                1, 3, 5, 7, 6);
        assertError("coverage glyphs, offset 2: glyph 7 at index 1", 1, 2, 7, 7);
        assertError("coverage glyphs, offset 2: glyph 32767 at index 1", 1, 2, 0x8000, 0x7FFF);
    }

    @Test
    void rejectsInvalidRanges() {
        assertError("glyph ranges, offset 0: range 0 ends at glyph 4 before its start 5", 2, 1, 5, 4, 0);
        assertError("glyph ranges, offset 0: range 0 ends", 2, 1, 0x8000, 0x7FFF, 0);
        String unsorted = "glyph ranges, offset 6: range 1 is not sorted or overlaps the previous one";
        assertError(unsorted, 2, 2, 5, 9, 0, 9, 10, 5); // overlap in one glyph
        assertError(unsorted, 2, 2, 5, 9, 0, 6, 7, 5); // nested
        assertError(unsorted, 2, 2, 5, 9, 0, 1, 2, 5);
    }

    @Test
    void rejectsIndexesThatAreNotConsecutive() {
        assertError("font file: coverage range 0 starts at index 1 instead of 0", 2, 1, 5, 9, 1);
        assertError("font file: coverage range 1 starts at index 4 instead of 5", 2, 2, 5, 9, 0, 11, 12, 4);
        assertError("font file: coverage range 1 starts at index 6 instead of 5", 2, 2, 5, 9, 0, 11, 12, 6);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3, 0x0100, 0xFFFF })
    void rejectsUnknownFormats(int format) {
        assertError("font file, offset 0: unsupported coverage format " + format, format, 0);
    }

    @Test
    void rejectsEveryTruncatedLength() {
        for (byte[] table : new byte[][] { words(1, 2, 5, 6), words(2, 2, 5, 9, 0, 11, 12, 5) }) {
            for (int length = 0; length < table.length; length++) {
                byte[] truncated = Arrays.copyOf(table, length);
                assertThrows(FontFormatException.class, () -> CoverageTable.read(new FontReader(truncated)),
                        "length " + length);
            }
        }
        assertError("font file: glyph ranges is out of bounds: offset 4, length 393210", 2, 0xFFFF, 1, 1, 0);
        assertError("font file: coverage glyphs is out of bounds: offset 4, length 131070", 1, 0xFFFF, 1);
    }

    @Test
    void ignoresDataAfterTheTable() throws FontFormatException {
        assertEquals(1, read(1, 1, 5, 4, 3).size());
        assertEquals(5, read(2, 1, 5, 9, 0, 1, 1, 1).size());
    }

    static byte[] words(int... values) {
        Data data = new Data();
        for (int value : values) {
            data.int16(value);
        }
        return data.toArray();
    }

    private static CoverageTable read(int... values) throws FontFormatException {
        return CoverageTable.read(new FontReader(words(values)));
    }

    /** Takes pairs of a glyph ID and its expected index. */
    private static void assertIndexes(CoverageTable table, int... expected) {
        for (int i = 0; i < expected.length; i += 2) {
            assertEquals(expected[i + 1], table.index(expected[i]), "glyph " + expected[i]);
        }
    }

    private static void assertError(String message, int... values) {
        String actual = assertThrows(FontFormatException.class, () -> read(values)).getMessage();
        assertTrue(actual.replaceAll(" \\(file offset \\d+\\)", "").startsWith(message), actual);
    }
}

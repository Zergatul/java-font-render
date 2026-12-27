package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static org.junit.jupiter.api.Assertions.*;

class ClassDefTableTest {

    @Test
    void readsClassesOfConsecutiveGlyphs() throws FontFormatException {
        assertClasses(read(1, 0x7FFF, 4, 3, 0, 0xFFFF, 1),
                0, 0, 0x7FFE, 0, 0x7FFF, 3, 0x8000, 0, 0x8001, 0xFFFF, 0x8002, 1, 0x8003, 0, 0xFFFF, 0);
    }

    @Test
    void readsClassesOfRanges() throws FontFormatException {
        assertClasses(read(2, 4, 3, 5, 2, 6, 6, 0, 0x7FFE, 0x8001, 0x8000, 0xFFFF, 0xFFFF, 2),
                0, 0, 2, 0, 3, 2, 5, 2, 6, 0, 7, 0,
                0x7FFD, 0, 0x7FFE, 0x8000, 0x8001, 0x8000, 0x8002, 0, 0xFFFE, 0, 0xFFFF, 2);
    }

    @Test
    void classesCanReachTheLastGlyph() throws FontFormatException {
        assertClasses(read(1, 0xFFFE, 2, 1, 2), 0xFFFD, 0, 0xFFFE, 1, 0xFFFF, 2);
        assertClasses(read(2, 1, 0, 0xFFFF, 7), 0, 7, 0x8000, 7, 0xFFFF, 7);
        assertError("font file, offset 2: 2 classes from glyph 65535 exceed the range of glyph IDs",
                1, 0xFFFF, 2, 1, 2);
    }

    @Test
    void canBeEmpty() throws FontFormatException {
        assertClasses(read(1, 5, 0), 0, 0, 5, 0);
        assertClasses(read(1, 0xFFFF, 0), 0xFFFF, 0);
        assertClasses(read(2, 0), 0, 0, 5, 0);
    }

    @Test
    void valuesThatAreNotGlyphIdsAreInClassZero() throws FontFormatException {
        for (ClassDefTable table : new ClassDefTable[] {
                read(1, 0, 2, 1, 1), read(1, 0xFFFF, 1, 1), read(2, 1, 0, 0xFFFF, 1) }) {
            assertClasses(table, -1, 0, 0x10000, 0, 0x1FFFF, 0, Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0);
        }
    }

    @Test
    void rejectsInvalidRanges() {
        assertError("glyph ranges, offset 0: range 0 ends at glyph 4 before its start 5", 2, 1, 5, 4, 1);
        String unsorted = "glyph ranges, offset 6: range 1 is not sorted or overlaps the previous one";
        assertError(unsorted, 2, 2, 5, 9, 1, 9, 10, 1); // even if the class is the same
        assertError(unsorted, 2, 2, 5, 9, 1, 1, 2, 2);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3, 0xFFFF })
    void rejectsUnknownFormats(int format) {
        assertError("font file, offset 0: unsupported class definition format " + format, format, 0, 0);
    }

    @Test
    void rejectsEveryTruncatedLength() {
        for (byte[] table : new byte[][] { words(1, 5, 2, 1, 2), words(2, 2, 5, 9, 1, 11, 12, 2) }) {
            for (int length = 0; length < table.length; length++) {
                byte[] truncated = Arrays.copyOf(table, length);
                assertThrows(FontFormatException.class, () -> ClassDefTable.read(new FontReader(truncated)),
                        "length " + length);
            }
        }
    }

    private static ClassDefTable read(int... values) throws FontFormatException {
        return ClassDefTable.read(new FontReader(words(values)));
    }

    /** Takes pairs of a glyph ID and its expected class. */
    private static void assertClasses(ClassDefTable table, int... expected) {
        for (int i = 0; i < expected.length; i += 2) {
            assertEquals(expected[i + 1], table.classOf(expected[i]), "glyph " + expected[i]);
        }
    }

    private static void assertError(String message, int... values) {
        String actual = assertThrows(FontFormatException.class, () -> read(values)).getMessage();
        assertTrue(actual.replaceAll(" \\(file offset \\d+\\)", "").startsWith(message), actual);
    }
}

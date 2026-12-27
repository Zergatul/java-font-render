package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CmapTableTest {

    private static final int MAX_GLYPHS = 65535;
    private static final int FORMAT_4_OFFSET = 12; // of the subtable when it is the only one
    private static final Segment TERMINATOR = new Segment(0xFFFF, 0xFFFF, 1, 0);

    @Test
    void mapsSegmentsWithDeltas() throws IOException {
        // Example from the OpenType specification.
        CmapTable table = read(format4(
                new Segment(10, 20, -9, 0), new Segment(30, 90, -18, 0), new Segment(153, 480, -80, 0), TERMINATOR));
        assertGlyphs(table, 0, 0, 9, 0, 10, 1, 20, 11, 21, 0, 29, 0, 30, 12, 90, 72, 91, 0,
                152, 0, 153, 73, 480, 400, 481, 0, 0xFFFE, 0, 0xFFFF, 0);
    }

    @Test
    void deltaWrapsInBothDirections() throws IOException {
        CmapTable table = read(format4(
                new Segment(0x10, 0x12, -0x11, 0), // -1, 0, 1
                new Segment(0x8000, 0x8002, 0x7FFF, 0), // 65535, 0, 1
                new Segment(0xF000, 0xF001, 0x1005, 0),
                TERMINATOR));
        assertGlyphs(table, 0x10, 0, 0x11, 0, 0x12, 1, 0x8000, 0, 0x8001, 0, 0x8002, 1, 0xF000, 5, 0xF001, 6);
    }

    @Test
    void rangeOffsetIsRelativeToItsOwnPosition() throws IOException {
        // Equal offsets in adjacent segments address adjacent elements of glyphIdArray.
        CmapTable table = read(format4(
                new int[] { 10, 11, 12, 13 },
                new Segment('A', 'B', 0, 8),
                new Segment('a', 'b', 0, 8),
                new Segment('x', 'x', 0, 10),
                TERMINATOR));
        assertGlyphs(table, 'A', 10, 'B', 11, 'C', 0, 'a', 11, 'b', 12, 'x', 13);
    }

    @Test
    void deltaAppliesToNonzeroGlyphsOfArray() throws IOException {
        CmapTable table = read(format4(
                new int[] { 1, 0, 3, 65535 }, new Segment('A', 'D', 7, 4), TERMINATOR));
        assertGlyphs(table, 'A', 8, 'B', 0, 'C', 10, 'D', 6);
    }

    @Test
    void lastSegmentCanMapGlyph() throws IOException {
        assertGlyphs(read(format4(new Segment(0xFFFF, 0xFFFF, 6, 0))), 0xFFFE, 0, 0xFFFF, 5);
        assertGlyphs(read(format4(new int[] { 9 }, new Segment(0xFFFF, 0xFFFF, 0, 2))), 0xFFFF, 9);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 4, 0xFFFE, 0xFFFF })
    void ignoresInvalidRangeOffsetOfLastSegment(int rangeOffset) throws IOException {
        CmapTable table = read(format4(new Segment('A', 'A', -60, 0), new Segment(0xFFFF, 0xFFFF, 6, rangeOffset)));
        assertGlyphs(table, 'A', 5, 0xFFFF, 0);
    }

    @Test
    void firstSegmentEndingAtOrAfterCodeWins() throws IOException {
        CmapTable table = read(format4(
                new Segment(20, 30, 0, 0), new Segment(10, 40, 100, 0), new Segment(35, 40, 200, 0), TERMINATOR));
        assertGlyphs(table, 15, 0, 20, 20, 30, 30, 31, 131, 40, 140, 41, 0);
    }

    @Test
    void format4DoesNotMapSupplementaryPlanes() throws IOException {
        CmapTable table = read(format4(new Segment(0, 0xFFFE, 1, 0), TERMINATOR));
        assertGlyphs(table, 'A', 'A' + 1, 0x10000, 0, 0x10000 + 'A', 0, 0x10FFFF, 0);
    }

    @Test
    void ignoresRedundantFieldsAndTrailingByteOfFormat4() throws IOException {
        byte[] subtable = Arrays.copyOf(format4(new Segment('A', 'A', 0, 0), TERMINATOR), 33);
        ByteBuffer.wrap(subtable)
                .putShort(2, (short) subtable.length)
                .putShort(4, (short) 1) // language
                .putShort(8, (short) 0xFFFF).putShort(10, (short) 0xFFFF).putShort(12, (short) 0xFFFF) // search hints
                .putShort(18, (short) 0xFFFF); // reservedPad
        assertGlyphs(read(subtable), 'A', 'A');
    }

    @Test
    void mapsGroupsInAllPlanes() throws IOException {
        CmapTable table = read(format12(
                'A', 'C', 1,
                'D', 'D', 50, // adjacent to the previous group
                0xFFFF, 0x10001, 10,
                0x1F600, 0x1F64F, 100,
                0x10FFFF, 0x10FFFF, 65534));
        assertGlyphs(table, 0, 0, '@', 0, 'A', 1, 'C', 3, 'D', 50, 'E', 0,
                0xFFFE, 0, 0xFFFF, 10, 0x10000, 11, 0x10001, 12, 0x10002, 0,
                0xF600, 0, 0x1F5FF, 0, 0x1F600, 100, 0x1F64F, 179, 0x1F650, 0,
                0x10FFFE, 0, 0x10FFFF, 65534);
    }

    @Test
    void groupValuesAreUnsigned() throws IOException {
        CmapTable table = read(format12(
                0, 9, 0xFFFFFFFFL, // must not wrap to glyph 0 and up
                'A', 'B', 0x80000000L,
                0x10FFFF, 0x80000000L, 7,
                0x80000001L, 0xFFFFFFFFL, 8));
        assertGlyphs(table, 0, 0, 1, 0, 9, 0, 'A', 0, 'B', 0, 0x10FFFE, 0, 0x10FFFF, 7, 0x110000, 0, -1, 0,
                Integer.MIN_VALUE, 0);
    }

    @Test
    void format12CanBeEmpty() throws IOException {
        assertGlyphs(read(format12()), 0, 0, 'A', 0, 0x10FFFF, 0);
    }

    @Test
    void format12IgnoresDataAfterGroups() throws IOException {
        byte[] subtable = Arrays.copyOf(format12('A', 'A', 1), 41);
        ByteBuffer.wrap(subtable).putInt(4, subtable.length);
        assertGlyphs(read(subtable), 'A', 1);
    }

    @Test
    void invalidScalarValuesAreNeverMapped() throws IOException {
        byte[] segments = format4(new Segment(0, 0xFFFE, 1, 0), TERMINATOR);
        byte[] groups = format12(0, 0xFFFFFFFFL, 1);
        for (byte[] subtable : new byte[][] { segments, groups }) {
            CmapTable table = read(subtable);
            assertGlyphs(table, 0xD7FF, 0xD800, 0xD800, 0, 0xDBFF, 0, 0xDC00, 0, 0xDFFF, 0, 0xE000, 0xE001,
                    -1, 0, Integer.MIN_VALUE, 0, 0x110000, 0, Integer.MAX_VALUE, 0);
        }
    }

    @Test
    void glyphsOutsideOfFontAreMissing() throws IOException {
        byte[] deltas = format4(new Segment('A', 'D', 8 - 'A', 0), TERMINATOR);
        byte[] array = format4(new int[] { 8, 9, 10, 11 }, new Segment('A', 'D', 0, 4), TERMINATOR);
        byte[] groups = format12('A', 'D', 8);
        for (byte[] subtable : new byte[][] { deltas, array, groups }) {
            CmapTable table = CmapTable.read(new FontReader(cmap(windows(subtable))), new MaxpTable(10));
            assertGlyphs(table, 'A', 8, 'B', 9, 'C', 0, 'D', 0);
        }
    }

    @Test
    void mislabeledWindowsRecordCannotHideSupplementaryCharacters() throws IOException {
        // Windows encoding 1 is BMP-only, even though this font paired it with a format 12 subtable.
        Subtable unicode = new Subtable(0, 4, format12(0x1F642, 0x1F642, 5));
        Subtable mislabeled = new Subtable(3, 1, mapA(12, 2));
        assertGlyphs(read(unicode, mislabeled), 0x1F642, 5, 'A', 0);
    }

    @Test
    void ranksSubtablesIndependentlyOfFileOrderExceptForTies() throws IOException {
        // From the most to the least preferred. Each one maps 'A' to its index plus one.
        int[][] kinds = {
                { 12, 3, 10 }, { 12, 0, 4 }, { 12, 3, 1 }, { 12, 0, 3 },
                { 4, 3, 1 }, { 4, 0, 3 }, { 4, 0, 2 }, { 4, 0, 1 }, { 4, 0, 0 }, { 4, 3, 10 }, { 4, 0, 4 }
        };
        Subtable[] subtables = new Subtable[kinds.length];
        for (int i = 0; i < kinds.length; i++) {
            subtables[i] = new Subtable(kinds[i][1], kinds[i][2], mapA(kinds[i][0], i + 1));
        }
        for (int i = 0; i < subtables.length; i++) {
            Subtable[] forward = Arrays.copyOfRange(subtables, i, subtables.length);
            Subtable[] backward = Arrays.asList(forward).reversed().toArray(Subtable[]::new);
            assertGlyphs(read(forward), 'A', i + 1);
            assertGlyphs(read(backward), 'A', i + 1);
        }

        assertGlyphs(read(new Subtable(3, 1, mapA(4, 1)), new Subtable(3, 1, mapA(4, 2))), 'A', 1);
    }

    @ParameterizedTest
    @CsvSource({ "0, 5", "0, 6", "1, 0", "1, 1", "2, 1", "3, 0", "3, 2", "3, 3", "3, 9", "3, 11", "4, 1", "65535, 1" })
    void ignoresOtherEncodings(int platform, int encoding) throws IOException {
        Subtable other = new Subtable(platform, encoding, mapA(12, 1));
        assertGlyphs(read(other, new Subtable(0, 0, mapA(4, 2))), 'A', 2);
        assertMessage("font file: no Unicode subtable in format 4 or 12 among 1 encoding records", cmap(other));

        // The content and location of an ignored subtable are irrelevant.
        byte[] data = cmap(other, new Subtable(0, 0, mapA(4, 2)));
        ByteBuffer.wrap(data).putInt(8, -1);
        assertGlyphs(readTable(data), 'A', 2);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 2, 6, 8, 10, 13, 14, 65535 })
    void ignoresOtherFormats(int format) throws IOException {
        byte[] subtable = { (byte) (format >> 8), (byte) format };
        assertGlyphs(read(new Subtable(3, 10, subtable), new Subtable(0, 3, mapA(4, 2))), 'A', 2);
        assertMessage("font file: no Unicode subtable in format 4 or 12 among 1 encoding records",
                cmap(new Subtable(3, 1, subtable)));
    }

    @Test
    void rejectsTableWithoutSubtables() {
        assertMessage("font file: no Unicode subtable in format 4 or 12 among 0 encoding records", cmap());
    }

    @Test
    void doesNotFallBackFromMalformedSubtable() {
        assertThrows(FontFormatException.class, () -> read(
                new Subtable(0, 3, mapA(4, 1)), new Subtable(3, 10, format12('B', 'A', 1))));
    }

    @Test
    void encodingRecordsCanShareSubtable() throws IOException {
        byte[] data = cmap(new Subtable(0, 3, new byte[0]), new Subtable(3, 1, mapA(4, 3)));
        assertGlyphs(readTable(data), 'A', 3);
    }

    @Test
    void rejectsUnsupportedVersion() {
        byte[] data = cmap(new Subtable(3, 1, mapA(4, 1)));
        data[1] = 1;
        assertMessage("font file, offset 0: unsupported version 1", data);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 11, 43, 44, Integer.MAX_VALUE, Integer.MIN_VALUE, -1 })
    void rejectsInvalidSubtableOffset(int offset) {
        byte[] data = cmap(new Subtable(3, 1, mapA(4, 1)));
        assertEquals(44, data.length);
        ByteBuffer.wrap(data).putInt(8, offset);
        assertThrows(FontFormatException.class, () -> readTable(data));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 3, 65535 })
    void rejectsInvalidSegmentCount(int segCountX2) {
        byte[] subtable = mapA(4, 1);
        ByteBuffer.wrap(subtable).putShort(6, (short) segCountX2);
        assertMessage("cmap format 4 subtable, offset 6 (file offset 18): segCountX2 must be positive and even, found "
                + segCountX2, cmap(new Subtable(3, 1, subtable)));
    }

    @Test
    void rejectsInvalidSegments() {
        String prefix = "cmap format 4 subtable, offset 16 (file offset 28): ";
        assertMessage(prefix + "segment 1 is not sorted by endCode", cmap(new Subtable(3, 1, format4(
                new Segment(20, 30, 0, 0), new Segment(10, 15, 0, 0), TERMINATOR))));
        assertMessage(prefix + "segment 1 ends at 0x0014 before its start 0x0015", cmap(new Subtable(3, 1, format4(
                new Segment(10, 15, 0, 0), new Segment(21, 20, 0, 0), TERMINATOR))));
        assertMessage(prefix + "the last segment must be 0xFFFF-0xFFFF, found 0x0014-0x001E",
                cmap(new Subtable(3, 1, format4(new Segment(10, 15, 0, 0), new Segment(20, 30, 0, 0)))));
        assertMessage(prefix + "the last segment must be 0xFFFF-0xFFFF, found 0xFFFE-0xFFFF",
                cmap(new Subtable(3, 1, format4(new Segment(10, 15, 0, 0), new Segment(0xFFFE, 0xFFFF, 1, 0)))));
    }

    @Test
    void acceptsRangeOffsetsUpToEndOfGlyphArray() throws IOException {
        CmapTable table = read(format4(new int[] { 1, 2, 3 }, new Segment('A', 'B', 0, 6), TERMINATOR));
        assertGlyphs(table, 'A', 2, 'B', 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {
            1, 5, 0xFFFF, // odd
            2, // inside idRangeOffset
            8, 10, 0xFFFE // the last or all glyphs are after the end
    })
    void rejectsInvalidRangeOffset(int rangeOffset) {
        assertMessage("cmap format 4 subtable, offset 28 (file offset 40): idRangeOffset " + rangeOffset
                + " of segment 0 points outside of glyphIdArray", cmap(new Subtable(3, 1, format4(
                        new int[] { 1, 2, 3 }, new Segment('A', 'B', 0, rangeOffset), TERMINATOR))));
    }

    @Test
    void rejectsInvalidGroups() {
        String prefix = "cmap format 12 groups, offset 12 (file offset 40): group 1 ";
        String unsorted = prefix + "is not sorted or overlaps the previous one";
        assertMessage(unsorted, cmap(new Subtable(3, 10, format12(20, 30, 1, 10, 15, 1))));
        assertMessage(unsorted, cmap(new Subtable(3, 10, format12(20, 30, 1, 30, 40, 1))));
        assertMessage(unsorted, cmap(new Subtable(3, 10, format12(20, 0xFFFFFFFFL, 1, 30, 40, 1))));
        assertMessage(prefix + "ends at 0x0028 before its start 0x0029",
                cmap(new Subtable(3, 10, format12(20, 30, 1, 41, 40, 1))));
        assertMessage(prefix + "ends at 0x0028 before its start 0x80000000",
                cmap(new Subtable(3, 10, format12(20, 30, 1, 0x80000000L, 40, 1))));
    }

    @ParameterizedTest
    @ValueSource(ints = {
            2, Integer.MAX_VALUE, Integer.MIN_VALUE, -1,
            0x15555556, 0x55555556 // 12 bytes per group wrap around to a small signed or unsigned size
    })
    void rejectsGroupCountBeyondSubtable(int numGroups) {
        byte[] subtable = Arrays.copyOf(format12('A', 'A', 1), 40); // more data follows the declared length
        ByteBuffer.wrap(subtable).putInt(12, numGroups);
        assertThrows(FontFormatException.class, () -> read(subtable));
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[][] tables = {
                cmap(new Subtable(3, 1, format4(new int[] { 1, 2 }, new Segment('A', 'B', 0, 4), TERMINATOR))),
                cmap(new Subtable(3, 10, format12('A', 'B', 1, 'D', 'E', 1)))
        };
        for (byte[] table : tables) {
            for (int length = 0; length < table.length; length++) {
                byte[] truncated = Arrays.copyOf(table, length);
                assertThrows(FontFormatException.class, () -> readTable(truncated), "length " + length);
            }
        }
    }

    @Test
    void rejectsEveryShorterDeclaredLength() {
        byte[] segments = cmap(new Subtable(
                3, 1, format4(new int[] { 1, 2 }, new Segment('A', 'B', 0, 4), TERMINATOR)));
        for (int length = 0; length < segments.length - FORMAT_4_OFFSET; length++) {
            ByteBuffer.wrap(segments).putShort(FORMAT_4_OFFSET + 2, (short) length);
            assertThrows(FontFormatException.class, () -> readTable(segments), "length " + length);
        }
        byte[] groups = cmap(new Subtable(3, 10, format12('A', 'B', 1)));
        for (int length = 0; length < groups.length - 12; length++) {
            ByteBuffer.wrap(groups).putInt(12 + 4, length);
            assertThrows(FontFormatException.class, () -> readTable(groups), "length " + length);
        }
    }

    @Test
    void subtableCannotReachPastTableIntoFile() throws IOException {
        byte[] segments = cmap(new Subtable(3, 1, mapA(4, 1)));
        byte[] groups = cmap(new Subtable(3, 10, mapA(12, 1)));
        for (byte[] data : new byte[][] { segments, groups }) {
            byte[] file = Arrays.copyOf(data, 100);
            assertGlyphs(readSlice(file, data.length), 'A', 1);
            // The low byte of the length in both formats.
            file[data == segments ? 12 + 3 : 12 + 7]++;
            assertThrows(FontFormatException.class, () -> readSlice(file, data.length));
        }
    }

    /** Checks pairs of a code point and its expected glyph ID. */
    private static void assertGlyphs(CmapTable table, int... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            int codePoint = pairs[i];
            assertEquals(pairs[i + 1], table.glyphId(codePoint), () -> String.format("code point 0x%04X", codePoint));
        }
    }

    private static void assertMessage(String expected, byte[] table) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> readTable(table));
        assertEquals(expected, e.getMessage());
    }

    private static CmapTable readSlice(byte[] file, int length) throws FontFormatException {
        return CmapTable.read(new FontReader(file).slice(0, length, "table 'cmap'"), new MaxpTable(MAX_GLYPHS));
    }

    private static CmapTable readTable(byte[] table) throws FontFormatException {
        return CmapTable.read(new FontReader(table), new MaxpTable(MAX_GLYPHS));
    }

    private static CmapTable read(Subtable... subtables) throws FontFormatException {
        return readTable(cmap(subtables));
    }

    private static CmapTable read(byte[] subtable) throws FontFormatException {
        return read(windows(subtable));
    }

    private static Subtable windows(byte[] subtable) {
        int format = ByteBuffer.wrap(subtable).getShort();
        return new Subtable(3, format == 12 ? 10 : 1, subtable);
    }

    private record Subtable(int platform, int encoding, byte[] data) {}

    private record Segment(int start, int end, int delta, int rangeOffset) {}

    /** Builds a table whose subtables follow the encoding records in the same order. */
    private static byte[] cmap(Subtable... subtables) {
        int offset = 4 + 8 * subtables.length;
        int size = offset + Arrays.stream(subtables).mapToInt(subtable -> subtable.data.length).sum();
        ByteBuffer table = ByteBuffer.allocate(size).putShort((short) 0).putShort((short) subtables.length);
        for (Subtable subtable : subtables) {
            table.putShort((short) subtable.platform).putShort((short) subtable.encoding).putInt(offset);
            offset += subtable.data.length;
        }
        for (Subtable subtable : subtables) {
            table.put(subtable.data);
        }
        return table.array();
    }

    private static byte[] mapA(int format, int glyphId) {
        return format == 12
                ? format12('A', 'A', glyphId)
                : format4(new Segment('A', 'A', glyphId - 'A', 0), TERMINATOR);
    }

    private static byte[] format4(Segment... segments) {
        return format4(new int[0], segments);
    }

    private static byte[] format4(int[] glyphIds, Segment... segments) {
        int size = 16 + 8 * segments.length + 2 * glyphIds.length;
        int highestSegment = Integer.highestOneBit(segments.length);
        ByteBuffer subtable = ByteBuffer.allocate(size)
                .putShort((short) 4).putShort((short) size).putShort((short) 0)
                .putShort((short) (2 * segments.length))
                .putShort((short) (2 * highestSegment))
                .putShort((short) Integer.numberOfTrailingZeros(highestSegment))
                .putShort((short) (2 * (segments.length - highestSegment)));
        for (Segment segment : segments) {
            subtable.putShort((short) segment.end);
        }
        subtable.putShort((short) 0);
        for (Segment segment : segments) {
            subtable.putShort((short) segment.start);
        }
        for (Segment segment : segments) {
            subtable.putShort((short) segment.delta);
        }
        for (Segment segment : segments) {
            subtable.putShort((short) segment.rangeOffset);
        }
        for (int glyphId : glyphIds) {
            subtable.putShort((short) glyphId);
        }
        return subtable.array();
    }

    /** Builds groups from triples of the start code, end code and start glyph ID. */
    private static byte[] format12(long... groups) {
        int size = 16 + 4 * groups.length;
        ByteBuffer subtable = ByteBuffer.allocate(size)
                .putShort((short) 12).putShort((short) 0).putInt(size).putInt(0).putInt(groups.length / 3);
        for (long value : groups) {
            subtable.putInt((int) value);
        }
        return subtable.array();
    }
}

package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class KernTableTest {

    private static final int HORIZONTAL = 1;
    private static final int MINIMUM = 2;
    private static final int CROSS_STREAM = 4;
    private static final int OVERRIDE = 8;

    @Test
    void readsSignedAdjustmentsOfUnsignedGlyphPairs() throws FontFormatException {
        KernTable table = read(table(pairs(HORIZONTAL,
                1, 2, -80, 1, 0x8000, 32767, 0x7FFF, 0xFFFF, 5, 0x8000, 1, -32768, 0xFFFF, 0, 7, 0xFFFF, 0xFFFF, -1)));
        assertFalse(table.isEmpty());
        assertEquals(-80, table.adjustment(1, 2));
        assertEquals(32767, table.adjustment(1, 0x8000));
        assertEquals(5, table.adjustment(0x7FFF, 0xFFFF));
        assertEquals(-32768, table.adjustment(0x8000, 1));
        assertEquals(7, table.adjustment(0xFFFF, 0));
        assertEquals(-1, table.adjustment(0xFFFF, 0xFFFF));
        for (int[] other : new int[][] { { 2, 1 }, { 0, 0 }, { 1, 3 }, { 0x7FFF, 1 }, { 0, 0xFFFF } }) {
            assertEquals(0, table.adjustment(other[0], other[1]));
        }
    }

    @Test
    void addsSubtablesAndHonorsOverrides() throws FontFormatException {
        byte[] first = pairs(HORIZONTAL, 1, 1, 10, 1, 2, 20, 1, 3, 30);
        byte[] second = pairs(HORIZONTAL, 1, 1, -4, 1, 4, 40);
        byte[] override = pairs(HORIZONTAL | OVERRIDE, 1, 2, 0, 1, 4, -7);
        byte[] last = pairs(HORIZONTAL, 1, 2, 3, 1, 3, 1);
        KernTable table = read(table(first, second, override, last));
        assertEquals(6, table.adjustment(1, 1));
        assertEquals(3, table.adjustment(1, 2)); // replaced by an explicit zero, then increased
        assertEquals(31, table.adjustment(1, 3)); // the override does not list this pair
        assertEquals(-7, table.adjustment(1, 4));
        assertEquals(20, read(table(override, first)).adjustment(1, 2)); // nothing to replace yet
    }

    @Test
    void tracesTheValuesOfEverySubtable() throws FontFormatException {
        KernTable table = read(table(
                pairs(HORIZONTAL, 1, 2, 20), pairs(HORIZONTAL | MINIMUM, 1, 2, 99),
                pairs(HORIZONTAL | OVERRIDE, 1, 2, 0), pairs(HORIZONTAL, 1, 3, 5), pairs(HORIZONTAL, 1, 2, -3)));
        Map<PairAdjustment.LegacySource, Integer> trace = new LinkedHashMap<>();
        assertEquals(-3, table.adjustment(1, 2, trace::put));
        assertEquals(List.of(
                Map.entry(new PairAdjustment.LegacySource(0, false), 20),
                Map.entry(new PairAdjustment.LegacySource(2, true), 0),
                Map.entry(new PairAdjustment.LegacySource(4, false), -3)), List.copyOf(trace.entrySet()));
        trace.clear();
        assertEquals(0, table.adjustment(2, 1, trace::put));
        assertEquals(Map.of(), trace);
    }

    @Test
    void sumsBeyond16Bits() throws FontFormatException {
        byte[] lowest = pairs(HORIZONTAL, 1, 2, -32768);
        assertEquals(-98304, read(table(lowest, lowest, lowest)).adjustment(1, 2));
    }

    @ParameterizedTest
    @ValueSource(ints = {
            0, HORIZONTAL | MINIMUM, HORIZONTAL | CROSS_STREAM, CROSS_STREAM, HORIZONTAL | MINIMUM | OVERRIDE,
            HORIZONTAL | 1 << 8, HORIZONTAL | 2 << 8, HORIZONTAL | 255 << 8 })
    void skipsUnsupportedCoverage(int coverage) throws FontFormatException {
        byte[] unsupported = pairs(coverage, 1, 2, 1000, 1, 3, 1000);
        KernTable table = read(table(unsupported, pairs(HORIZONTAL, 1, 2, -5), unsupported));
        assertEquals(-5, table.adjustment(1, 2));
        assertEquals(0, table.adjustment(1, 3));
        assertTrue(read(table(unsupported)).isEmpty());
    }

    @Test
    void skipsUnknownSubtableVersions() throws FontFormatException {
        byte[] unknown = new Data().int16(1).int16(7).int16(HORIZONTAL).int8(0).toArray(); // has an odd length
        KernTable table = read(table(unknown, pairs(HORIZONTAL, 1, 2, -5)));
        assertEquals(-5, table.adjustment(1, 2));
    }

    @Test
    void ignoresReservedCoverageBitsAndSearchHints() throws FontFormatException {
        byte[] subtable = pairs(HORIZONTAL | 0xF0, 1, 2, -5);
        ByteBuffer.wrap(subtable).putShort(8, (short) -1).putShort(10, (short) -1).putShort(12, (short) -1);
        assertEquals(-5, read(table(subtable)).adjustment(1, 2));
    }

    @Test
    void canHaveNoPairs() throws FontFormatException {
        assertTrue(read(table()).isEmpty());
        KernTable table = read(table(pairs(HORIZONTAL), pairs(HORIZONTAL)));
        assertTrue(table.isEmpty());
        assertEquals(0, table.adjustment(0, 0));
    }

    @Test
    void acceptsUnsortedPairs() throws FontFormatException {
        KernTable table = read(table(pairs(HORIZONTAL, 0x9000, 1, 3, 2, 9, 1, 2, 1, -2)));
        assertEquals(3, table.adjustment(0x9000, 1));
        assertEquals(1, table.adjustment(2, 9));
        assertEquals(-2, table.adjustment(2, 1));
    }

    @Test
    void rejectsRepeatedPairs() {
        assertError("kern pairs: more than one value for glyphs 40000 and 50000",
                table(pairs(HORIZONTAL, 40000, 50000, 1, 1, 2, 3, 40000, 50000, -1)));
    }

    /** Calibri and Cambria have a wrapped length, and Corbel Bold a saturated one. */
    @ParameterizedTest
    @CsvSource({ "10920, 65534", "10921, 4", "10921, 65535", "26706, 29178", "14457, 65535", "65535, 8" })
    void readsMorePairsThanTheLengthCanDescribe(int count, int length) throws FontFormatException {
        byte[] large = largeSubtable(count, length);
        for (byte[] data : new byte[][] { table(large), table(large, pairs(HORIZONTAL, 0, 1, 1000)) }) {
            KernTable table = read(data);
            assertEquals(-1, table.adjustment(0, 0));
            assertEquals(-1 - (count - 1) % 100, table.adjustment((count - 1) / 256, (count - 1) % 256));
            assertEquals(0, table.adjustment(count / 256, count % 256));
        }
        assertEquals(998, read(table(large, pairs(HORIZONTAL, 0, 1, 1000))).adjustment(0, 1));

        byte[] complete = table(large);
        assertThrows(FontFormatException.class, () -> read(Arrays.copyOf(complete, complete.length - 1)));
    }

    @Test
    void rejectsLengthsThatDoNotMatchThePairs() {
        assertError("font file, offset 4: subtable length 19 is too small for 1 pairs",
                table(withLength(pairs(HORIZONTAL, 1, 2, 3), 19)));
        assertThrows(FontFormatException.class, () -> read(table(withLength(pairs(0, 1, 2, 3), 19)))); // vertical
        for (int length : new int[] { 0, 14, 29177, 29179, 65534 }) { // neither wrapped nor saturated
            assertThrows(FontFormatException.class, () -> read(table(largeSubtable(26706, length))));
        }
        assertError("font file, offset 4: subtable length 5 is too small",
                table(withLength(pairs(HORIZONTAL | 2 << 8), 5), pairs(HORIZONTAL, 1, 2, 3)));
    }

    @Test
    void paddingBelongsToTheSubtable() throws FontFormatException {
        byte[] padded = withLength(Arrays.copyOf(pairs(HORIZONTAL, 1, 2, 3), 24), 24);
        assertEquals(7, read(table(padded, pairs(HORIZONTAL, 1, 2, 4))).adjustment(1, 2));
        assertEquals(3, read(table(padded)).adjustment(1, 2));
        assertThrows(FontFormatException.class, () -> read(table(withLength(pairs(HORIZONTAL, 1, 2, 3), 1000))));
        assertThrows(FontFormatException.class, () -> read(
                table(withLength(pairs(HORIZONTAL, 1, 2, 3), 1000), pairs(HORIZONTAL, 1, 2, 4))));
    }

    @Test
    void rejectsTruncatedFinalSubtablesEvenWhenNoPairsAreRead() {
        for (byte[] last : new byte[][] { pairs(HORIZONTAL), pairs(0, 1, 2, 3), pairs(HORIZONTAL | 2 << 8) }) {
            byte[] data = table(pairs(HORIZONTAL, 1, 2, 3), last);
            assertThrows(FontFormatException.class, () -> read(Arrays.copyOf(data, data.length - 1)));
        }
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] table = table(pairs(HORIZONTAL, 1, 2, 3), pairs(0, 1, 2, 3), pairs(HORIZONTAL, 1, 2, 3, 4, 5, 6));
        for (int length = 0; length < table.length; length++) {
            byte[] truncated = Arrays.copyOf(table, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    @Test
    void rejectsOtherTableVersions() {
        assertError("font file, offset 0: unsupported version 1",
                new Data().int16(1).int16(0).int16(0).int16(0).toArray()); // Apple's version 1.0
    }

    static byte[] table(byte[]... subtables) {
        Data table = new Data().int16(0).int16(subtables.length);
        for (byte[] subtable : subtables) {
            table.bytes(subtable);
        }
        return table.toArray();
    }

    /** Creates a subtable with triples of the left glyph, the right glyph and the value. */
    static byte[] pairs(int coverage, int... values) {
        int count = values.length / 3;
        Data subtable = new Data().int16(0).int16(14 + 6 * count).int16(coverage).int16(count).bytes(new byte[6]);
        for (int value : values) {
            subtable.int16(value);
        }
        return subtable.toArray();
    }

    /** Creates sorted pairs with values from -1 to -100. The numbers of the pairs are split into bytes for the IDs. */
    private static byte[] largeSubtable(int count, int length) {
        ByteBuffer subtable = ByteBuffer.allocate(14 + 6 * count)
                .putShort((short) 0).putShort((short) length).putShort((short) HORIZONTAL).putShort((short) count);
        subtable.position(14);
        for (int i = 0; i < count; i++) {
            subtable.putShort((short) (i / 256)).putShort((short) (i % 256)).putShort((short) (-1 - i % 100));
        }
        return subtable.array();
    }

    private static byte[] withLength(byte[] subtable, int length) {
        ByteBuffer.wrap(subtable).putShort(2, (short) length);
        return subtable;
    }

    private static KernTable read(byte[] table) throws FontFormatException {
        return KernTable.read(new FontReader(table));
    }

    private static void assertError(String message, byte[] table) {
        String actual = assertThrows(FontFormatException.class, () -> read(table)).getMessage();
        assertTrue(actual.replaceAll(" \\(file offset \\d+\\)", "").startsWith(message), actual);
    }
}

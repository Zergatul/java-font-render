package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class HmtxTableTest {

    @Test
    void readsMetricsForEveryGlyph() throws IOException {
        HmtxTable table = read(bytes(500, -20, 65535, 32767), 2, 2);
        assertEquals(2, table.numGlyphs());
        assertEquals(new GlyphMetrics(500, -20), table.metrics(0));
        assertEquals(new GlyphMetrics(65535, 32767), table.metrics(1));
    }

    @Test
    void trailingGlyphsShareLastAdvanceButKeepTheirBearings() throws IOException {
        HmtxTable table = read(bytes(500, 10, 40000, -1, -32768, 0, 25), 2, 5);
        assertEquals(5, table.numGlyphs());
        assertEquals(new GlyphMetrics(500, 10), table.metrics(0));
        assertEquals(new GlyphMetrics(40000, -1), table.metrics(1));
        assertEquals(new GlyphMetrics(40000, -32768), table.metrics(2));
        assertEquals(new GlyphMetrics(40000, 0), table.metrics(3));
        assertEquals(new GlyphMetrics(40000, 25), table.metrics(4));
    }

    @Test
    void readsMonospacedFontWithMaximumGlyphCount() throws IOException {
        int[] values = new int[65536];
        values[0] = 600;
        values[65535] = -5;
        assertEquals(new GlyphMetrics(600, -5), read(bytes(values), 1, 65535).metrics(65534));
    }

    @Test
    void ignoresDataAfterMetrics() throws IOException {
        assertEquals(new GlyphMetrics(1, 2), read(bytes(1, 2, 3), 1, 1).metrics(0));
    }

    @Test
    void rejectsMoreMetricsThanGlyphs() {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(bytes(1, 2, 3, 4), 2, 1));
        assertEquals("font file: numberOfHMetrics must be from 1 to the glyph count 1, found 2", e.getMessage());
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] table = bytes(500, 10, 600, 20, 30, 40);
        for (int length = 0; length < table.length; length++) {
            byte[] truncated = Arrays.copyOf(table, length);
            assertThrows(FontFormatException.class, () -> read(truncated, 2, 4), "length " + length);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 2, 65535, Integer.MAX_VALUE, Integer.MIN_VALUE })
    void rejectsUnknownGlyph(int glyphId) throws IOException {
        HmtxTable table = read(bytes(1, 2, 3), 1, 2);
        assertThrows(IndexOutOfBoundsException.class, () -> table.metrics(glyphId));
    }

    private static byte[] bytes(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * 2);
        for (int value : values) {
            buffer.putShort((short) value);
        }
        return buffer.array();
    }

    private static HmtxTable read(byte[] table, int numberOfHMetrics, int numGlyphs) throws FontFormatException {
        HheaTable hhea = HheaTable.read(new FontReader(HheaTableTest.validTable(numberOfHMetrics).array()));
        return HmtxTable.read(new FontReader(table), hhea, new MaxpTable(numGlyphs));
    }
}

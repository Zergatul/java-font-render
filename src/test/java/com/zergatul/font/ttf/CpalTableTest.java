package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CpalTableTest {

    private static final int[] COLORS = { 0xFF112233, 0x80445566, 0x00778899, 0xFFFFFFFF };

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void readsPalettes(int version) throws FontFormatException {
        CpalTable table = read(table(version, 2, new int[] { 0, 2, 1, 0 }, COLORS)); // overlapping and equal ones
        assertEquals(4, table.paletteCount());
        assertEquals(2, table.entryCount());
        int[][] expected = {
                { COLORS[0], COLORS[1] }, { COLORS[2], COLORS[3] },
                { COLORS[1], COLORS[2] }, { COLORS[0], COLORS[1] } };
        for (int palette = 0; palette < expected.length; palette++) {
            for (int entry = 0; entry < 2; entry++) {
                assertEquals(expected[palette][entry], table.color(palette, entry));
            }
        }
        for (int[] missing : new int[][] { { -1, 0 }, { 4, 0 }, { 0, -1 }, { 0, 2 }, { 0, ColorLayer.FOREGROUND } }) {
            assertThrows(IndexOutOfBoundsException.class, () -> table.color(missing[0], missing[1]));
        }
    }

    @Test
    void colorsAreStoredAsBlueGreenRedAlpha() throws FontFormatException {
        byte[] data = table(0, 1, new int[] { 0 }, 0);
        ByteBuffer.wrap(data).put(data.length - 4, new byte[] { 0x11, 0x22, 0x33, (byte) 0x80 });
        assertEquals(0x80332211, read(data).color(0, 0));
    }

    @Test
    void ignoresTypesAndLabels() throws FontFormatException {
        byte[] data = table(1, 2, new int[] { 0 }, COLORS);
        Arrays.fill(data, 14, 26, (byte) 0xFF);
        assertEquals(COLORS[1], read(data).color(0, 1));
    }

    /** Largest possible numbers of palettes and colors, which would be 16 GiB if they were copied. */
    @Test
    void sharedPalettesCostNothing() throws FontFormatException {
        CpalTable table = read(table(0, 0xFFFF, new int[0xFFFF], new int[0xFFFF]));
        assertEquals(0xFFFF, table.paletteCount());
        assertEquals(0, table.color(0xFFFE, 0xFFFE));
    }

    @Test
    void rejectsMalformedData() {
        assertThrows(FontFormatException.class, () -> read(table(2, 2, new int[] { 0 }, COLORS)));
        assertThrows(FontFormatException.class, () -> read(table(0, 0, new int[] { 0 }, COLORS)));
        assertThrows(FontFormatException.class, () -> read(table(0, 2, new int[0], COLORS)));
        assertThrows(FontFormatException.class, () -> read(table(0, 2, new int[] { 0, 3 }, COLORS)));
        assertThrows(FontFormatException.class, () -> read(table(0, 5, new int[] { 0 }, COLORS)));
        assertThrows(FontFormatException.class, () -> read(table(0, 1, new int[] { 0xFFFF }, COLORS)));
        for (int offset : new int[] { 0, 13, 15, 1000, -1 }) { // the first ones are inside of the header
            byte[] data = table(0, 2, new int[] { 0 }, COLORS);
            ByteBuffer.wrap(data).putInt(8, offset);
            assertThrows(FontFormatException.class, () -> read(data), "offset " + offset);
        }
        for (int version = 0; version <= 1; version++) {
            byte[] data = table(version, 2, new int[] { 0, 2 }, COLORS);
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
            }
        }
    }

    private static CpalTable read(byte[] data) throws FontFormatException {
        return CpalTable.read(new FontReader(data));
    }

    /**
     * Creates a table.
     *
     * @param firstColors index of the first color of each palette
     * @param colors      all colors as ARGB
     */
    static byte[] table(int version, int entryCount, int[] firstColors, int... colors) {
        int headerSize = 12 + 2 * firstColors.length + (version == 0 ? 0 : 12);
        ByteBuffer table = ByteBuffer.allocate(headerSize + 4 * colors.length);
        table.putShort((short) version).putShort((short) entryCount).putShort((short) firstColors.length);
        table.putShort((short) colors.length).putInt(headerSize);
        for (int first : firstColors) {
            table.putShort((short) first);
        }
        table.position(headerSize);
        for (int color : colors) {
            table.put((byte) color).put((byte) (color >> 8)).put((byte) (color >> 16)).put((byte) (color >> 24));
        }
        return table.array();
    }
}

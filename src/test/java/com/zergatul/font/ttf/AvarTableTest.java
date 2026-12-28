package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class AvarTableTest {

    private static final int ONE = 0x10000;

    private static final double[] EMPTY = {};
    private static final double[] CURVED = { -1, -1, -0.5, -0.75, 0, 0, 0.5, 0.25, 0.75, 0.25, 1, 1 };

    /** Positions for which an axis without a map has to return the same value. */
    private static final int[] SAMPLES = { -ONE, -ONE + 1, -40000, -1, 0, 1, 3, 12345, ONE / 2, ONE - 1, ONE };

    @Test
    void interpolatesBetweenPoints() throws FontFormatException {
        AvarTable table = read(table(CURVED));
        int[][] expected = {
                { -ONE, -ONE }, { -ONE / 2, -ONE * 3 / 4 }, { 0, 0 }, { ONE / 2, ONE / 4 }, { ONE, ONE }, // points
                { -ONE * 3 / 4, -ONE * 7 / 8 }, { -ONE / 4, -ONE * 3 / 8 }, { ONE / 4, ONE / 8 },
                { ONE * 5 / 8, ONE / 4 }, { ONE * 3 / 4, ONE / 4 }, // a constant part
                { ONE * 7 / 8, ONE * 5 / 8 },
        };
        for (int[] pair : expected) {
            assertEquals(pair[1], table.map(0, pair[0]), "at " + pair[0]);
        }
        int previous = -ONE;
        for (int value = -ONE; value <= ONE; value++) {
            int mapped = table.map(0, value);
            assertTrue(mapped >= previous && mapped <= ONE);
            previous = mapped;
        }
    }

    /** Division and multiplication count as one step, so the result is the nearest 16.16 number. */
    @Test
    void roundsOnce() throws FontFormatException {
        AvarTable table = read(table(new double[] { -1, -1, 0, 0, 0.75, 0.5, 1, 1 }));
        assertEquals(1, table.map(0, 1)); // 2/3
        assertEquals(1, table.map(0, 2)); // 4/3, which would become 2 if the position in the segment was rounded too
        assertEquals(2, table.map(0, 3));
        assertEquals(3, table.map(0, 5)); // 10/3
        AvarTable half = read(table(new double[] { -1, -1, -0.5, -0.25, 0, 0, 0.5, 0.25, 1, 1 }));
        assertEquals(1, half.map(0, 1)); // 0.5
        assertEquals(0, half.map(0, -1)); // -0.5
    }

    @Test
    void axesAreIndependent() throws FontFormatException {
        AvarTable table = read(table(EMPTY, CURVED, new double[] { -1, -1, 0, 0, 1, 1 }));
        for (int value : SAMPLES) {
            assertEquals(value, table.map(0, value));
            assertEquals(value, table.map(2, value));
        }
        assertEquals(ONE / 4, table.map(1, ONE / 2));
        for (int axis : new int[] { -1, 3 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> table.map(axis, 0));
        }
    }

    /** Without any of them, the specification does not allow the map to have an effect. */
    @Test
    void mapsNeedTheirRequiredPoints() throws FontFormatException {
        double[][] incomplete = {
                { 0.5, 0.25 },
                { 0, 0, 0.5, 0.25, 1, 1 },
                { -1, -1, 0.5, 0.25, 1, 1 },
                { -1, -1, 0, 0, 0.5, 0.25 },
                { -1, -0.9, 0, 0, 0.5, 0.25, 1, 1 },
                { -1, -1, 0, 0.1, 0.5, 0.25, 1, 1 },
                { -1, -1, 0, 0, 0.5, 0.25, 1, 0.9 },
                { -1, -1, -0.5, 0.5, 0, 0, 1, 1 }, // 0 is ignored, because it goes back
        };
        for (double[] map : incomplete) {
            AvarTable table = read(table(map, CURVED));
            for (int value : SAMPLES) {
                assertEquals(value, table.map(0, value), () -> Arrays.toString(map));
            }
            assertEquals(ONE / 4, table.map(1, ONE / 2));
        }
    }

    @Test
    void ignoresPointsOutOfOrder() throws FontFormatException {
        double[][] unordered = {
                { -1, -1, -1, -0.5, -0.5, -0.75, 0, 0, 0.5, 0.25, 0.75, 0.25, 1, 1 }, // repeated
                { -1, -1, -0.5, -0.75, 0, 0, -0.25, 0.1, 0.5, 0.25, 0.75, 0.25, 1, 1 }, // back in the first value
                { -1, -1, -0.5, -0.75, 0, 0, 0.5, 0.25, 0.6, 0.2, 0.75, 0.25, 1, 1, 1, 1 }, // and in the second one
        };
        AvarTable expected = read(table(CURVED));
        for (double[] map : unordered) {
            AvarTable table = read(table(map));
            for (int value = -ONE; value <= ONE; value += 97) {
                assertEquals(expected.map(0, value), table.map(0, value), () -> Arrays.toString(map));
            }
        }
    }

    @Test
    void pointsOutsideOfTheRangeHaveNoEffect() throws FontFormatException {
        AvarTable table = read(table(new double[] { -2, -1.5, -1, -1, 0, 0, 1, 1, 1.5, 1.75 }));
        for (int value : SAMPLES) {
            assertEquals(value, table.map(0, value));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "0, 0, unsupported version 0.0",
            "0, 2, unsupported version 2.0",
            "0, 3, unsupported version 3.0",
            "6, 0, 'there are maps for 0 axes, but the font has 1'",
            "6, 2, 'there are maps for 2 axes, but the font has 1'",
    })
    void rejectsInvalidHeaders(int offset, int value, String message) {
        byte[] data = table(CURVED);
        ByteBuffer.wrap(data).putShort(offset, (short) value);
        String actual = assertThrows(FontFormatException.class, () -> read(data, 1)).getMessage();
        assertTrue(actual.endsWith(message), actual);
    }

    @Test
    void acceptsMinorVersionsAndIgnoresReservedFields() throws FontFormatException {
        byte[] data = Arrays.copyOf(table(CURVED), 100);
        ByteBuffer.wrap(data).putShort(2, (short) 7).putShort(4, (short) -1);
        assertEquals(ONE / 4, read(data, 1).map(0, ONE / 2));
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] data = table(CURVED, EMPTY, CURVED);
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated, 3), "length " + length);
        }
    }

    // Helpers

    private static AvarTable read(byte[] data) throws FontFormatException {
        return read(data, ByteBuffer.wrap(data).getShort(6));
    }

    private static AvarTable read(byte[] data, int axisCount) throws FontFormatException {
        return AvarTable.read(new FontReader(data), axisCount);
    }

    /** @param maps for each axis, pairs of a default normalized coordinate and the final one */
    static byte[] table(double[]... maps) {
        int size = 8 + Arrays.stream(maps).mapToInt(map -> 2 + 2 * map.length).sum();
        ByteBuffer table = ByteBuffer.allocate(size)
                .putInt(0x00010000).putShort((short) 0).putShort((short) maps.length);
        for (double[] map : maps) {
            table.putShort((short) (map.length / 2));
            for (double value : map) {
                table.putShort((short) Math.round(value * 16384));
            }
        }
        return table.array();
    }
}

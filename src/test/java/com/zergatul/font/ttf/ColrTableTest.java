package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static org.junit.jupiter.api.Assertions.*;

class ColrTableTest {

    private static final int NUM_GLYPHS = 20;
    private static final int ENTRIES = 3;

    private static final int[][] LAYERS = { { 4, 0 }, { 5, 2 }, { 4, FOREGROUND }, { 19, 1 } };

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void readsLayersFromBottomToTop(int version) throws FontFormatException {
        ColrTable table = read(table(version, new int[][] { { 2, 0, 2 }, { 3, 1, 3 }, { 19, 3, 1 } }, LAYERS));
        assertFalse(table.isEmpty());
        assertEquals(List.of(new ColorLayer(4, 0), new ColorLayer(5, 2)), table.layers(2));
        // These layers overlap with those of the other glyphs.
        assertEquals(List.of(new ColorLayer(5, 2), new ColorLayer(4, FOREGROUND), new ColorLayer(19, 1)),
                table.layers(3));
        assertEquals(List.of(new ColorLayer(19, 1)), table.layers(19));
        assertEquals(List.of(false, true, false),
                table.layers(3).stream().map(ColorLayer::usesForeground).toList());
        for (int other : new int[] { -1, 0, 1, 4, 18, 20, 0xFFFF, 0x10002 }) {
            assertEquals(List.of(), table.layers(other));
        }
        assertThrows(UnsupportedOperationException.class, () -> table.layers(2).clear());
        assertThrows(IndexOutOfBoundsException.class, () -> table.layers(2).get(2));
        assertThrows(IndexOutOfBoundsException.class, () -> table.layers(3).get(-1));
    }

    /** Paint graphs do not get in the way, and glyphs that are only there have no layers. */
    @Test
    void ignoresTheRestOfVersion1() throws FontFormatException {
        byte[] data = table(1, new int[][] { { 2, 0, 1 } }, LAYERS);
        Arrays.fill(data, 14, 34, (byte) 0xFF);
        assertEquals(1, read(data).layers(2).size());

        ByteBuffer onlyGraphs = ByteBuffer.allocate(34).putShort(0, (short) 1).putInt(14, 34);
        assertTrue(read(onlyGraphs.array()).isEmpty());
        assertThrows(FontFormatException.class, () -> read(Arrays.copyOf(onlyGraphs.array(), 33)));
    }

    @Test
    void glyphsWithoutLayersAreNotColored() throws FontFormatException {
        ColrTable table = read(table(0, new int[][] { { 2, 0, 0 }, { 3, 0xFFFF, 0 } }, LAYERS));
        assertTrue(table.isEmpty());
        assertEquals(List.of(), table.layers(2));
        assertEquals(List.of(), table.layers(3));
        assertTrue(read(new byte[14]).isEmpty()); // null offsets
    }

    @Test
    void recordsCanBeInAnyOrderAndShareBytes() throws FontFormatException {
        // The layers come first, and the second one is also the start of the only base glyph.
        ColrTable table = read(CoverageTableTest.words(0, 1, 0, 18, 0, 14, 2, 4, 0, 5, 0, 1));
        assertEquals(List.of(new ColorLayer(4, 0)), table.layers(5));
    }

    @Test
    void rejectsMalformedRecords() {
        int[][] base = { { 2, 0, 2 } };
        assertError("unsupported version 2", table(2, base, LAYERS));
        assertError("ascending order", table(0, new int[][] { { 3, 0, 1 }, { 2, 0, 1 } }, LAYERS));
        assertError("ascending order", table(0, new int[][] { { 3, 0, 1 }, { 3, 1, 1 } }, LAYERS));
        assertError("base glyph 20 does not exist", table(0, new int[][] { { NUM_GLYPHS, 0, 1 } }, LAYERS));
        assertError("out of range, count is 4", table(0, new int[][] { { 3, 2, 3 } }, LAYERS));
        assertError("out of range, count is 4", table(0, new int[][] { { 3, 0xFFFF, 0xFFFF } }, LAYERS));
        // Also if no glyph uses the layer
        assertError("layer glyph 20 does not exist", table(0, base, new int[][] { { 1, 0 }, { 1, 0 }, { 20, 0 } }));
        assertError("palette entry 3 does not exist", table(0, base, new int[][] { { 1, 0 }, { 1, ENTRIES } }));
        assertError("palette entry 65534 does not exist", table(0, base, new int[][] { { 1, 0 }, { 1, 0xFFFE } }));
    }

    @Test
    void rejectsInvalidOffsets() {
        int[] positions = { 4, 8 };
        for (int position : positions) {
            for (int offset : new int[] { 0, 13, 1000, Integer.MAX_VALUE, -1 }) {
                byte[] data = table(0, new int[][] { { 2, 0, 2 } }, LAYERS);
                ByteBuffer.wrap(data).putInt(position, offset);
                assertThrows(FontFormatException.class, () -> read(data), position + ": " + offset);
            }
        }
        // The header of version 1 is longer.
        byte[] data = table(1, new int[][] { { 2, 0, 2 } }, LAYERS);
        ByteBuffer.wrap(data).putInt(8, 14);
        assertThrows(FontFormatException.class, () -> read(data));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void rejectsTruncatedData(int version) {
        byte[] data = table(version, new int[][] { { 2, 0, 2 }, { 3, 1, 3 } }, LAYERS);
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    /** Copying the layers of every glyph would take many gigabytes. */
    @Test
    void sharedLayersCostNothing() {
        int count = 0xFFFF;
        int[][] base = new int[count][];
        int[][] layers = new int[count][];
        for (int i = 0; i < count; i++) {
            base[i] = new int[] { i, 0, count };
            layers[i] = new int[] { i, 0 };
        }
        byte[] data = table(0, base, layers);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            ColrTable table = ColrTable.read(new FontReader(data), count, ENTRIES);
            for (int i = 0; i < count; i++) {
                assertEquals(count, table.layers(i).size());
                assertEquals(count - 1, table.layers(i).getLast().glyphId());
            }
        });
    }

    private static void assertError(String message, byte[] data) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(data));
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    private static ColrTable read(byte[] data) throws FontFormatException {
        return ColrTable.read(new FontReader(data), NUM_GLYPHS, ENTRIES);
    }

    /**
     * Creates a table.
     *
     * @param baseGlyphs glyph ID, index of the first layer and number of layers for each
     * @param layers     glyph ID and palette entry for each
     */
    static byte[] table(int version, int[][] baseGlyphs, int[][] layers) {
        int headerSize = version == 0 ? 14 : 34;
        int layersOffset = headerSize + 6 * baseGlyphs.length;
        ByteBuffer table = ByteBuffer.allocate(layersOffset + 4 * layers.length);
        table.putShort((short) version).putShort((short) baseGlyphs.length).putInt(headerSize).putInt(layersOffset);
        table.putShort((short) layers.length).position(headerSize);
        for (int[][] records : new int[][][] { baseGlyphs, layers }) {
            for (int[] record : records) {
                for (int value : record) {
                    table.putShort((short) value);
                }
            }
        }
        return table.array();
    }
}

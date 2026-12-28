package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static com.zergatul.font.ttf.VariationBuilder.hvar;
import static com.zergatul.font.ttf.VariationBuilder.list;
import static org.junit.jupiter.api.Assertions.*;

class HvarTableTest {

    /** Adjustments from the default to the greatest value of a single axis. */
    private static final byte[] STORE = VariationBuilder.store(1, new double[][] { { 0, 1, 1 } },
            list(0, new int[] { 0 }, new int[] { 10 }, new int[] { -20 }, new int[] { 30 }),
            list(1, new int[] { 0 }, new int[] { 1000 }, new int[] { -2000 }));

    private static final byte[] MAP = VariationBuilder.map(0, 1, 4, new int[] { 1, 1 }, new int[] { 0, 2 });

    @Test
    void glyphsUseTheFirstListWithoutAMap() throws FontFormatException {
        HvarTable table = read(hvar(STORE));
        table.checkAdvanceWidths();
        RegionScalars half = table.scalars(coordinates(0.5));
        assertEquals(5, table.advanceWidthDelta(0, half));
        assertEquals(-10, table.advanceWidthDelta(1, half));
        assertEquals(15, table.advanceWidthDelta(2, half));
        // Unlike in a map, the last one does not count for further glyphs. Neither does the next list.
        assertEquals(0, table.advanceWidthDelta(3, half));
        assertEquals(0, table.advanceWidthDelta(0xFFFF, half));
        assertTrue(table.leftSideBearingDelta(0, half).isEmpty());
        assertTrue(table.rightSideBearingDelta(0, half).isEmpty());
    }

    @Test
    void mapsAreIndependent() throws FontFormatException {
        byte[] left = VariationBuilder.map(1, 2, 8, new int[] { 1, 0 });
        byte[] right = VariationBuilder.map(0, 4, 16, new int[] { 0xFFFF, 0xFFFF }, new int[] { 0, 1 });
        HvarTable table = read(hvar(STORE, MAP, left, right));
        RegionScalars scalars = table.scalars(coordinates(1));
        assertEquals(-2000, table.advanceWidthDelta(0, scalars));
        assertEquals(30, table.advanceWidthDelta(1, scalars));
        assertEquals(30, table.advanceWidthDelta(500, scalars)); // the last entry
        assertEquals(1000, table.leftSideBearingDelta(0, scalars).orElseThrow());
        assertEquals(1000, table.leftSideBearingDelta(7, scalars).orElseThrow());
        assertEquals(0, table.rightSideBearingDelta(0, scalars).orElseThrow()); // item that does not vary
        assertEquals(-20, table.rightSideBearingDelta(1, scalars).orElseThrow());

        table = read(hvar(STORE, null, left));
        assertEquals(-20, table.advanceWidthDelta(1, scalars));
        assertEquals(1000, table.leftSideBearingDelta(1, scalars).orElseThrow());
    }

    @Test
    void malformedMapsDoNotAffectOthers() throws FontFormatException {
        byte[] broken = { 9, 0, 0, 1, 0 };
        HvarTable table = read(hvar(STORE, broken, MAP, broken));
        RegionScalars scalars = table.scalars(coordinates(1));
        // Using the implicit order instead would silently yield wrong widths.
        assertError("map of advance widths, offset 0", table::checkAdvanceWidths);
        assertError("unsupported format 9", () -> table.advanceWidthDelta(0, scalars));
        assertEquals(-2000, table.leftSideBearingDelta(0, scalars).orElseThrow());
        assertError("map of right side bearings, offset 0", () -> table.rightSideBearingDelta(0, scalars));

        byte[] data = hvar(STORE, MAP, MAP);
        ByteBuffer.wrap(data).putInt(8, 19).putInt(12, data.length + 1);
        HvarTable offsets = read(data);
        assertError("offset 19 of the map of advance widths is inside the header", offsets::checkAdvanceWidths);
        assertError("map of left side bearings is out of bounds", () -> offsets.leftSideBearingDelta(0, scalars));
    }

    @Test
    void malformedListsOnlyAffectTheirGlyphs() throws FontFormatException {
        byte[] store = VariationBuilder.store(1, new double[][] { { 0, 1, 1 } },
                list(0, new int[] { 5 }, new int[] { 1 }), list(0, new int[] { 0 }, new int[] { 7 }));
        HvarTable table = read(hvar(
                store, VariationBuilder.map(0, 1, 4, new int[] { 0, 0 }, new int[] { 1, 0 }, new int[] { 2, 0 })));
        RegionScalars scalars = table.scalars(coordinates(1));
        assertError("region 5 does not exist", () -> table.advanceWidthDelta(0, scalars));
        assertEquals(7, table.advanceWidthDelta(1, scalars));
        assertEquals(0, table.advanceWidthDelta(2, scalars));
    }

    @Test
    void rejectsUnusableTables() throws FontFormatException {
        byte[] data = hvar(STORE, MAP);
        read(ByteBuffer.wrap(data.clone()).putShort(2, (short) 7).array()); // Minor versions are compatible.
        assertError("unsupported version 2.0",
                () -> read(ByteBuffer.wrap(data.clone()).putShort(0, (short) 2).array()));
        assertError("offset 0 of the item variation store is inside the header", () -> read(hvar(null, MAP)));
        assertError("item variation store, offset 0", () -> read(hvar(new byte[20], MAP)));
        assertError("there are regions for 1 axes, but the font has 2",
                () -> HvarTable.read(new FontReader(data), 2));
        for (int length = 0; length < 20 + 8; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    /** Some fonts have this if their metrics do not vary. */
    @Test
    void axesDoNotMatterWithoutRegions() throws FontFormatException {
        HvarTable table = read(hvar(VariationBuilder.store(0, new double[0][], list(0, new int[0], new int[0]))));
        table.checkAdvanceWidths();
        assertEquals(0, table.advanceWidthDelta(0, table.scalars(coordinates(1))));
    }

    @Test
    void damagedDataCausesNoOtherExceptions() {
        byte[] data = hvar(STORE, MAP, VariationBuilder.map(1, 2, 8, new int[] { 1, 0 }), MAP);
        Random random = new Random(41);
        int accepted = 0;
        for (int i = 0; i < 20_000; i++) {
            byte[] damaged = data.clone();
            for (int j = random.nextInt(3); j >= 0; j--) {
                damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            }
            try {
                HvarTable table = read(damaged);
                RegionScalars scalars = table.scalars(coordinates(0.3));
                for (int glyphId = 0; glyphId < 4; glyphId++) {
                    assertTrue(Double.isFinite(table.advanceWidthDelta(glyphId, scalars)
                            + table.leftSideBearingDelta(glyphId, scalars).orElse(0)
                            + table.rightSideBearingDelta(glyphId, scalars).orElse(0)));
                }
                accepted++;
            } catch (FontFormatException _) {
                // expected for many of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 20_000, accepted + " were accepted");
    }

    private static HvarTable read(byte[] data) throws FontFormatException {
        return HvarTable.read(new FontReader(data), 1);
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}

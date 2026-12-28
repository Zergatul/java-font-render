package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.Random;

import static com.zergatul.font.ttf.CffIndexTest.bytes;
import static org.junit.jupiter.api.Assertions.*;

class ItemVariationStoreTest {

    private static final double[][] REGIONS = { { 0, 1, 1 }, { -1, -1, 0 }, { 0, 0, 0 } };

    @Test
    void readsListsOfRegions() throws FontFormatException {
        ItemVariationStore store = read(Cff2Builder.store(1, REGIONS, new int[] { 1 }, new int[] {},
                new int[] { 2, 0, 2 }));
        assertEquals(1, store.axisCount());
        assertEquals(3, store.regionCount());
        assertEquals(3, store.dataCount());
        assertArrayEquals(new int[] { 1 }, store.regions(0));
        assertArrayEquals(new int[] {}, store.regions(1));
        assertArrayEquals(new int[] { 2, 0, 2 }, store.regions(2));
        assertArrayEquals(new double[] { 0 }, store.defaultScalars(0));
        assertArrayEquals(new double[] {}, store.defaultScalars(1));
        assertArrayEquals(new double[] { 1, 0, 1 }, store.defaultScalars(2));
        assertError("variation data 3 does not exist, there are 3", () -> store.regions(3));
        assertError("variation data -1 does not exist, there are 3", () -> store.defaultScalars(-1));
    }

    @ParameterizedTest
    @CsvSource({
            "0, 1, 1, 0", "0.5, 0.75, 1, 0", "-1, -1, 0, 0", "-1, -0.5, -0.25, 0", "0, 0.5, 0.5, 0",
            // The axis does not matter, or its coordinates are invalid, which has the same meaning.
            "0, 0, 0, 1", "-1, 0, 1, 1", "0, 0, 1, 1", "-1, 0.5, 1, 1", "-1, -0.5, 1, 1", "1, 0.5, 1, 1", "0, 1, 0.5, 1",
    })
    void regionsCanAffectTheDefaultInstance(double start, double peak, double end, double scalar)
            throws FontFormatException {
        assertArrayEquals(new double[] { scalar }, scalars(1, start, peak, end));
        // Every axis has to agree.
        assertArrayEquals(new double[] { scalar }, scalars(2, 0, 0, 0, start, peak, end));
        assertArrayEquals(new double[] { 0 }, scalars(2, 0, 1, 1, start, peak, end));
    }

    private static double[] scalars(int axisCount, double... region) throws FontFormatException {
        return read(Cff2Builder.store(axisCount, new double[][] { region }, new int[] { 0 })).defaultScalars(0);
    }

    @Test
    void storesCanBeEmpty() throws FontFormatException {
        ItemVariationStore store = read(Cff2Builder.store(2, new double[0][]));
        assertEquals(2, store.axisCount());
        assertEquals(0, store.regionCount());
        assertEquals(0, store.dataCount());
        assertError("variation data 0 does not exist, there are 0", () -> store.regions(0));
    }

    @Test
    void deltasOfOtherTablesAreIgnored() throws FontFormatException {
        byte[] data = Cff2Builder.store(1, REGIONS, new int[] { 0, 1 });
        data[data.length - 10 + 1] = 7; // number of items
        data[data.length - 10 + 3] = 2; // number of deltas with 16 bits
        assertArrayEquals(new int[] { 0, 1 }, read(data).regions(0));
    }

    @Test
    void malformedListsDoNotAffectOthers() throws FontFormatException {
        byte[] data = Cff2Builder.store(1, REGIONS, null, new int[] { 3 }, new int[] { 1 }, new int[] { 1 },
                new int[] { 0 });
        data[8 + 3 * 4 + 1] = 1; // offset of the fourth one
        data[data.length - 3] = 9; // number of regions of the last one
        ItemVariationStore store = read(data);
        assertError("variation data 0 has invalid offset 0", () -> store.regions(0));
        assertError("region 3 does not exist, there are 3", () -> store.regions(1));
        assertArrayEquals(new int[] { 1 }, store.regions(2));
        assertError("variation data 3 is out of bounds", () -> store.regions(3));
        assertError("region indexes of variation data 4 is out of bounds", () -> store.regions(4));
    }

    @Test
    void rejectsInvalidHeaders() {
        assertError("unsupported format 2", () -> read(bytes(0, 2, 0, 0, 0, 8, 0, 0, 0, 1, 0, 0)));
        assertError("offset 7 of the variation regions is inside the header",
                () -> read(bytes(0, 1, 0, 0, 0, 7, 0, 0, 0, 1, 0, 0)));
        assertError("offset 0 of the variation regions", () -> read(bytes(0, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0)));
        assertError("variation regions is out of bounds",
                () -> read(bytes(0, 1, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 1, 0, 0)));
        assertError("invalid number of regions 32768", () -> read(bytes(0, 1, 0, 0, 0, 8, 0, 0, 0, 0, 0x80, 0)));
        // These regions would have 12 GB.
        assertError("variation regions is out of bounds",
                () -> read(bytes(0, 1, 0, 0, 0, 8, 0, 0, 0xFF, 0xFF, 0x7F, 0xFF)));
    }

    @Test
    void costOfListsDoesNotDependOnTheNumberOfAxes() throws FontFormatException {
        // Every list refers 65,535 times to a region with 10,000 axes.
        int[] list = new int[0xFFFF];
        ItemVariationStore store = read(Cff2Builder.store(10_000, new double[][] { new double[30_000] }, list));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (int i = 0; i < 100; i++) {
                assertEquals(1, store.defaultScalars(0)[0xFFFE]);
            }
        });
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] data = Cff2Builder.store(1, REGIONS, new int[] { 0, 1 }, new int[] { 2 });
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> {
                ItemVariationStore store = read(truncated);
                store.regions(0);
                store.regions(1);
            }, "length " + length);
        }
    }

    @Test
    void damagedDataCausesNoOtherExceptions() {
        byte[] data = Cff2Builder.store(1, REGIONS, new int[] { 0, 1 }, new int[] { 2 });
        Random random = new Random(36);
        int accepted = 0;
        for (int i = 0; i < 20_000; i++) {
            byte[] damaged = data.clone();
            damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            try {
                ItemVariationStore store = read(damaged);
                accepted++;
                store.defaultScalars(0);
                store.defaultScalars(1);
            } catch (FontFormatException _) {
                // expected for most of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 20_000, accepted + " were accepted");
    }

    private static ItemVariationStore read(byte[] data) throws FontFormatException {
        return ItemVariationStore.read(new FontReader(data));
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}

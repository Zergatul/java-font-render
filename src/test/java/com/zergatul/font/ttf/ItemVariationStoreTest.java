package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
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
        assertArrayEquals(new double[] { 0 }, store.defaultScalars().get(0));
        assertArrayEquals(new double[] {}, store.defaultScalars().get(1));
        assertArrayEquals(new double[] { 1, 0, 1 }, store.defaultScalars().get(2));
        assertError("variation data 3 does not exist, there are 3", () -> store.regions(3));
        assertError("variation data -1 does not exist, there are 3", () -> store.defaultScalars().get(-1));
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

    /** The scalar rises from the start to the peak and falls to the end, where it is 0 already. */
    @ParameterizedTest
    @CsvSource({
            "0, 1, 1, 0.25, 0.25", "0, 1, 1, 1, 1", "0, 1, 1, -0.5, 0", "-1, -1, 0, -0.25, 0.25", "-1, -1, 0, 1, 0",
            "0, 0.5, 1, 0.125, 0.25", "0, 0.5, 1, 0.5, 1", "0, 0.5, 1, 0.625, 0.75", "0, 0.5, 1, 1, 0",
            "0.25, 0.5, 0.75, 0.25, 0", "0.25, 0.5, 0.75, 0.75, 0", "-1, -0.5, -0.25, -0.75, 0.5",
            // The peak counts even if it is the start or the end.
            "0.5, 0.5, 1, 0.5, 1", "0.5, 0.5, 1, 0.25, 0", "0, 0.5, 0.5, 0.5, 1", "0.5, 0.5, 0.5, 0.5, 1",
            // The smallest steps
            "0, 0.00006103515625, 1, 0.00006103515625, 1", "0, 1, 1, 0.00006103515625, 0.00006103515625",
            // Ignored axes
            "0, 0, 1, 0.5, 1", "-1, 0.5, 1, -0.75, 1", "1, 0.5, 1, 0.25, 1", "0, 1, 0.5, 0.75, 1",
    })
    void regionsAreInterpolated(double start, double peak, double end, double coordinate, double scalar)
            throws FontFormatException {
        ItemVariationStore store = read(Cff2Builder.store(1, new double[][] { { start, peak, end } }, new int[] { 0 }));
        assertArrayEquals(new double[] { scalar }, store.scalars(coordinates(coordinate)).get(0));
        assertArrayEquals(store.defaultScalars().get(0), store.scalars(coordinates(0)).get(0));
    }

    @Test
    void scalarsOfAllAxesAreMultiplied() throws FontFormatException {
        double[][] regions = {
                { 0, 1, 1, 0, 0, 0, 0, 0, 0 }, { 0, 1, 1, -1, -1, 0, 0, 0, 0 }, { 0, 1, 1, -1, -1, 0, 0, 0.5, 1 },
        };
        ItemVariationStore store = read(Cff2Builder.store(3, regions, new int[] { 2, 0, 1, 0 }));
        RegionScalars scalars = store.scalars(coordinates(0.5, -0.25, 0.75));
        assertArrayEquals(new double[] { 0.0625, 0.5, 0.125, 0.5 }, scalars.get(0));
        assertArrayEquals(new double[] { 0, 0.5, 0.125, 0.5 },
                store.scalars(coordinates(0.5, -0.25, -0.75)).get(0));
        assertArrayEquals(new double[] { 0, 0, 0, 0 }, store.scalars(coordinates(0, -1, 0.5)).get(0));

        // Neither other positions nor callers can change a result.
        scalars.get(0)[0] = 9;
        assertArrayEquals(new double[] { 0.0625, 0.5, 0.125, 0.5 }, scalars.get(0));
        assertError("variation data 1 does not exist, there are 1", () -> scalars.get(1));
    }

    @Test
    void otherPositionsNeedTheSameNumberOfAxes() throws FontFormatException {
        ItemVariationStore store = read(Cff2Builder.store(1, REGIONS, new int[] { 0, 1, 2 }));
        for (NormalizedCoordinates other : List.of(coordinates(), coordinates(0, 0))) {
            assertSame(store.defaultScalars(), store.scalars(other));
        }
        assertError("there are regions for 1 axes, but the font has 2", () -> store.scalars(coordinates(1, 0)));
    }

    static NormalizedCoordinates coordinates(double... values) {
        return new NormalizedCoordinates(
                Arrays.stream(values).mapToInt(value -> (int) (value * NormalizedCoordinates.ONE)).toArray());
    }

    private static double[] scalars(int axisCount, double... region) throws FontFormatException {
        return read(Cff2Builder.store(axisCount, new double[][] { region }, new int[] { 0 })).defaultScalars().get(0);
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
                assertEquals(1, store.defaultScalars().get(0)[0xFFFE]);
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
                store.defaultScalars().get(0);
                store.defaultScalars().get(1);
                if (store.axisCount() == 1) {
                    for (double scalar : store.scalars(coordinates(0.3)).get(0)) {
                        assertTrue(scalar >= 0 && scalar <= 1);
                    }
                }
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

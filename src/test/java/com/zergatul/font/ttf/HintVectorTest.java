package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class HintVectorTest {

    @ParameterizedTest
    @CsvSource({
            "1, 0, 16384, 0", "-5, 0, -16384, 0", "0, 32767, 0, 16384", "0, -32768, 0, -16384",
            "1, 1, 11585, 11585", "-32768, -32768, -11585, -11585", "3, 4, 9830, 13107", "-3, 4, -9830, 13107",
            "3, -4, 9830, -13107",
    })
    void normalizes(int x, int y, int expectedX, int expectedY) {
        assertEquals(new HintVector(expectedX, expectedY), HintVector.normalize(x, y));
    }

    @Test
    void staysCloseToTheExactVector() {
        int[] values = { 1, 2, 7, 100, 16384, 32767, 32768, 1_000_000, Integer.MAX_VALUE, Integer.MIN_VALUE };
        for (int x : values) {
            for (int y : values) {
                double length = Math.hypot(x, y);
                HintVector vector = HintVector.normalize(x, y);
                assertEquals(x / length * HintVector.ONE, vector.x(), 1.5, x + " " + y);
                assertEquals(y / length * HintVector.ONE, vector.y(), 1.5, x + " " + y);
            }
        }
    }

    @Test
    void rejectsVectorWithoutDirection() {
        assertThrows(IllegalArgumentException.class, () -> HintVector.normalize(0, 0));
    }

    /** The coordinates are 2.14 numbers of a matrix as 16.16 ones. */
    @ParameterizedTest
    @CsvSource({
            "0, 0, 0", "0, -65536, 65536", "-131072, 0, 131072", "12, -16, 20", "-196608, 262144, 327680",
            "65536, 65536, 92682", "-46340, 46340, 65535", "-131072, -131072, 185364", "4, 131072, 131072",
            "536870912, 1, 536870913", "-536870912, 536870912, 759250123",
    })
    void measuresLength(int x, int y, int expected) {
        assertEquals(expected, HintVector.length(x, y));
    }

    @Test
    void lengthIsCloseToTheExactOne() {
        for (int x = -0x20000; x <= 0x20000; x += 1028) {
            for (int y = -0x20000; y <= 0x20000; y += 1028) {
                assertEquals(Math.hypot(x, y), HintVector.length(x, y), 0.51, x + " " + y);
            }
        }
    }

    @Test
    void projectsPositions() {
        assertEquals(7, HintVector.X_AXIS.project(7, 100));
        assertEquals(100, HintVector.Y_AXIS.project(7, 100));
        assertEquals(-7, new HintVector(-HintVector.ONE, 0).project(7, 100));
        assertEquals(50, new HintVector(9830, 13107).project(30, 40)); // 3-4-5
        // The other coordinate does not count if one of them is rounded to 1.
        assertEquals(7, new HintVector(HintVector.ONE, 100).project(7, 10000));
        assertEquals(10000, new HintVector(100, HintVector.ONE).project(7, 10000));
        // Ties go away from zero, after adding both products.
        HintVector vector = new HintVector(HintVector.ONE / 2, HintVector.ONE / 4);
        assertArrayEquals(new int[] { 1, -1, 1, 0, -1 }, new int[] { vector.project(1, 0), vector.project(-1, 0),
                vector.project(1, 1), vector.project(0, 1), vector.project(-1, -1) });
        // Only the result loses bits.
        assertEquals(Integer.MIN_VALUE, new HintVector(-HintVector.ONE, 0).project(Integer.MIN_VALUE, 0));
        assertEquals(0x3FFFFFFF, vector.project(Integer.MAX_VALUE, -1));
    }

    @Test
    void multipliesCoordinates() {
        HintVector vector = new HintVector(HintVector.ONE / 2, -HintVector.ONE / 4);
        assertArrayEquals(new int[] { 2, -2, 5 },
                new int[] { vector.multiplyX(3), vector.multiplyX(-3), vector.multiplyX(10) });
        assertArrayEquals(new int[] { -1, 1, -3 },
                new int[] { vector.multiplyY(3), vector.multiplyY(-2), vector.multiplyY(10) });
    }
}

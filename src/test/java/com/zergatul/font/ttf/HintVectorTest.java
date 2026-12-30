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
}

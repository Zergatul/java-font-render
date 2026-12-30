package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class HintRoundingTest {

    @ParameterizedTest
    @CsvSource({ // distance, to grid, half grid, double grid, down, up, off
            "0, 0, 32, 0, 0, 0, 0", "1, 0, 32, 0, 0, 64, 1", "15, 0, 32, 0, 0, 64, 15", "16, 0, 32, 32, 0, 64, 16",
            "31, 0, 32, 32, 0, 64, 31", "32, 64, 32, 32, 0, 64, 32", "48, 64, 32, 64, 0, 64, 48",
            "63, 64, 32, 64, 0, 64, 63", "64, 64, 96, 64, 64, 64, 64", "65, 64, 96, 64, 64, 128, 65",
    })
    void roundsNegativeDistancesLikePositiveOnes(
            int distance, int grid, int halfGrid, int doubleGrid, int down, int up, int off) {
        for (int sign : distance == 0 ? new int[] { 1 } : new int[] { 1, -1 }) {
            assertEquals(sign * grid, HintRounding.TO_GRID.round(sign * distance));
            assertEquals(sign * halfGrid, HintRounding.TO_HALF_GRID.round(sign * distance));
            assertEquals(sign * doubleGrid, HintRounding.TO_DOUBLE_GRID.round(sign * distance));
            assertEquals(sign * down, HintRounding.DOWN_TO_GRID.round(sign * distance));
            assertEquals(sign * up, HintRounding.UP_TO_GRID.round(sign * distance));
            assertEquals(sign * off, HintRounding.OFF.round(sign * distance));
        }
    }

    @Test
    void overflowsNeverChangeTheSign() {
        assertEquals(0, HintRounding.TO_GRID.round(Integer.MAX_VALUE));
        assertEquals(0, HintRounding.UP_TO_GRID.round(Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE - 63, HintRounding.DOWN_TO_GRID.round(Integer.MAX_VALUE));
        assertEquals(Integer.MIN_VALUE, HintRounding.TO_GRID.round(Integer.MIN_VALUE));
        assertEquals(Integer.MIN_VALUE, HintRounding.OFF.round(Integer.MIN_VALUE));
    }

    @Test
    void decodesSelector() {
        assertEquals(new HintRounding(32, 0, 31, false), HintRounding.of(0x00, false));
        assertEquals(new HintRounding(64, 16, -24, false), HintRounding.of(0x51, false));
        assertEquals(new HintRounding(128, 64, 0, false), HintRounding.of(0xA4, false));
        assertEquals(new HintRounding(64, 48, 88, false), HintRounding.of(0xFF, false)); // the reserved period
        assertEquals(HintRounding.of(0x48, false), HintRounding.of(0xFFFFFF48, false));
        assertEquals(HintRounding.TO_GRID, HintRounding.of(0x48, false));
        assertEquals(HintRounding.UP_TO_GRID, HintRounding.of(0x40, false));
        // Periods of half the square root of 2, whose fractions of 1/64 are cut off
        assertEquals(new HintRounding(22, 0, 22, true), HintRounding.of(0x00, true));
        assertEquals(new HintRounding(45, 11, -17, true), HintRounding.of(0x51, true));
        assertEquals(new HintRounding(90, 67, 124, true), HintRounding.of(0xBF, true));
    }

    @ParameterizedTest
    @CsvSource({
            // The example of the specification: from -0.25 to 0.75 becomes 0.25, and so on. Negative numbers mirror it.
            "88, 0, 16", "88, 47, 16", "88, 48, 80", "88, 111, 80", "88, 112, 144",
            "88, -1, -16", "88, -47, -16", "88, -48, -80",
            // The sign would change: 0 - 48 - 24 is negative, so the result is the phase.
            "113, 0, 48", "113, -1, -48", "113, 135, 48", "113, 136, 112", "113, -136, -112",
    })
    void roundsWithSelectors(int selector, int distance, int expected) {
        assertEquals(expected, HintRounding.of(selector, false).round(distance));
    }

    @ParameterizedTest
    @CsvSource({ // period 45, phase 0, threshold 22, and then phase 33 and threshold -17
            "72, 22, 0", "72, 23, 45", "72, 67, 45", "72, 68, 90", "72, -22, 0", "72, -23, -45",
            "113, 0, 33", "113, 94, 33", "113, 95, 78", "113, -94, -33", "113, -95, -78",
    })
    void roundsDiagonally(int selector, int distance, int expected) {
        assertEquals(expected, HintRounding.of(selector, true).round(distance));
    }
}

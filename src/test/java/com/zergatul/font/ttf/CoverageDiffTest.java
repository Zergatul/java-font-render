package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoverageDiffTest {

    @Test
    void identicalMasksHaveNoError() {
        byte[] mask = { 0, 42, (byte) 255 };
        assertEquals(new CoverageDiff(0, 0, 0), CoverageDiff.compare(mask, mask.clone()));
    }

    @Test
    void coverageIsUnsigned() {
        byte[] expected = { 0, 127, (byte) 255, 42 };
        byte[] actual = { (byte) 255, (byte) 128, 0, 42 };
        assertEquals(new CoverageDiff(3, 255, 511), CoverageDiff.compare(expected, actual));
    }

    @Test
    void rejectsDifferentLengths() {
        assertThrows(IllegalArgumentException.class, () -> CoverageDiff.compare(new byte[1], new byte[2]));
    }
}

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
    void alignsMasksWithDifferentBounds() {
        CoverageMask large = new CoverageMask(-1, -2, 2, 2, new byte[] { 0, 1, 2, 3 });
        CoverageMask small = new CoverageMask(0, -2, 1, 3, new byte[] { 1, 3, 9 });
        assertEquals(new CoverageDiff(2, 9, 11), CoverageDiff.compare(large, small));
        assertEquals(new CoverageDiff(2, 9, 11), CoverageDiff.compare(small, large));
        assertEquals(new CoverageDiff(3, 3, 6), CoverageDiff.compare(large, CoverageMask.EMPTY));
        assertEquals(new CoverageDiff(0, 0, 0), CoverageDiff.compare(CoverageMask.EMPTY, CoverageMask.EMPTY));
    }

    @Test
    void comparesDistantMasksWithoutAllocatingTheGap() {
        CoverageMask first = new CoverageMask(-1_000_000, 0, 1, 1, new byte[] { 23 });
        CoverageMask second = new CoverageMask(1_000_000, 4000, 1, 1, new byte[] { 47 });
        assertEquals(new CoverageDiff(2, 47, 70), CoverageDiff.compare(first, second));
    }

    @Test
    void rejectsDifferentLengths() {
        assertThrows(IllegalArgumentException.class, () -> CoverageDiff.compare(new byte[1], new byte[2]));
    }
}

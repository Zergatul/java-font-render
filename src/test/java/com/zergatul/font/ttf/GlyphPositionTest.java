package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.zergatul.font.ttf.GlyphPosition.unrestricted;
import static com.zergatul.font.ttf.GlyphOutlineTest.*;
import static com.zergatul.font.ttf.Rasterizer.MAX_DISTANCE;
import static org.junit.jupiter.api.Assertions.*;

class GlyphPositionTest {

    @ParameterizedTest
    @CsvSource({
            "0, 0, 0",
            "-0.0, 0, 0",
            "0.3, 0, 0.3",
            "7, 7, 0",
            "7.625, 7, 0.625",
            "0.9999999999999999, 0, 0.9999999999999999",
            "-0.25, -1, 0.75",
            "-1, -1, 0",
            "-1.0000000000000002, -2, 0.9999999999999998",
    })
    void splitsEachAxis(double value, int whole, double fraction) {
        assertEquals(new GlyphPosition.Unrestricted(whole, 5, fraction, 0.5), unrestricted(value, 5.5));
        assertEquals(new GlyphPosition.Unrestricted(5, whole, 0.5, fraction), unrestricted(5.5, value));
    }

    @Test
    void fractionThatWouldRoundToOneCarries() {
        GlyphPosition origin = new GlyphPosition.Unrestricted(0, 0, 0, 0);
        assertEquals(origin, unrestricted(-1e-20, -Double.MIN_VALUE));
        assertEquals(origin, unrestricted(-0x1p-54, -0x1p-54));
        // The next one still has a fraction.
        assertEquals(new GlyphPosition.Unrestricted(-1, -1, Math.nextDown(1.0), Math.nextDown(1.0)),
                unrestricted(-0x1p-53, -0x1p-53));
    }

    @Test
    void acceptsRangeInclusively() {
        assertEquals(new GlyphPosition.Unrestricted(MAX_DISTANCE, -MAX_DISTANCE, 0, 0),
                unrestricted(MAX_DISTANCE, -MAX_DISTANCE));
    }

    @ParameterizedTest
    @ValueSource(doubles = {
            MAX_DISTANCE + 0.5, -MAX_DISTANCE - 0.5,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejectsInvalidCoordinates(double value) {
        assertThrows(IllegalArgumentException.class, () -> unrestricted(value, 0));
        assertThrows(IllegalArgumentException.class, () -> unrestricted(0, value));
    }

    @Test
    void placesSharedMask() {
        CoverageMask mask = new CoverageMask(-1, -3, 2, 1, new byte[] { 1, 2 });
        PlacedMask first = unrestricted(10.25, 20.5).place(mask);
        PlacedMask second = unrestricted(-9.75, -19.5).place(mask);
        assertEquals(new PlacedMask(9, 17, mask), first);
        assertEquals(new PlacedMask(-11, -23, mask), second);
        assertSame(mask, first.mask());
        assertSame(mask, second.mask());
    }

    @Test
    void placesMasksOfQuantizedPositions() {
        GlyphOutline square = outline(contour(on(0, 0), on(1, 0), on(1, 1), on(0, 1)));
        SubpixelPositioning positioning = new SubpixelPositioning(4, 1);
        GlyphPosition.Quantized position = positioning.resolve(3.2, 7.4);
        CoverageMask mask = new ReferenceSupersamplingRasterizer(8)
                .rasterize(square, 1, position.fractionX(), position.fractionY());
        assertArrayEquals(new byte[] { (byte) 191, 64 }, mask.coverage());
        assertEquals(new PlacedMask(3, 6, mask), position.place(mask));

        // Any position with the same indices can use the same mask.
        GlyphPosition.Quantized other = positioning.resolve(-0.8, -2);
        assertEquals(position.indexX(), other.indexX());
        assertEquals(position.indexY(), other.indexY());
        assertEquals(new PlacedMask(-1, -3, mask), other.place(mask));
    }
}

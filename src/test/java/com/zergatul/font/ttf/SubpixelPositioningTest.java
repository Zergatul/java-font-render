package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.zergatul.font.ttf.Rasterizer.MAX_DISTANCE;
import static com.zergatul.font.ttf.SubpixelPositioning.MAX_STEPS;
import static org.junit.jupiter.api.Assertions.*;

class SubpixelPositioningTest {

    @ParameterizedTest
    @CsvSource({
            // Whole pixels
            "1, 0, 0, 0",
            "1, -0.0, 0, 0",
            "1, 0.49999999999999994, 0, 0",
            "1, 0.5, 1, 0",
            "1, 2.5, 3, 0",
            "1, -0.49999999999999994, 0, 0",
            "1, -0.5, 0, 0",
            "1, -0.5000000000000001, -1, 0",
            "1, -1.5, -1, 0",
            "1, -1.5000000000000002, -2, 0",
            // Halves
            "2, 0.24999999999999997, 0, 0",
            "2, 0.25, 0, 1",
            "2, 0.75, 1, 0",
            "2, -0.25, 0, 0",
            "2, -0.25000000000000006, -1, 1",
            "2, -0.75, -1, 1",
            // Quarters
            "4, 0.12499999999999999, 0, 0",
            "4, 0.125, 0, 1",
            "4, 7.6, 7, 2",
            "4, 7.8749, 7, 3",
            "4, 7.875, 8, 0",
            "4, -0.125, 0, 0",
            "4, -0.12500000000000003, -1, 3",
            "4, -0.375, -1, 3",
            "4, -1, -1, 0",
            "4, -1e-20, 0, 0",
            // Others
            "3, 0.33, 0, 1",
            "3, 0.5, 0, 2",
            "3, -0.5, -1, 2",
            "3, -0.1, 0, 0",
            "8, 0.9375, 1, 0",
            "8, -0.9375, -1, 1",
            "64, 0.9921875, 1, 0",
            "64, 0.992, 0, 63",
    })
    void roundsEachAxisToNearest(int steps, double value, int whole, int index) {
        SubpixelPositioning horizontal = new SubpixelPositioning(steps, 1);
        GlyphPosition.Quantized x = horizontal.resolve(value, 5.25);
        assertEquals(new GlyphPosition.Quantized(horizontal, whole, 5, index, 0), x);
        assertEquals((double) index / steps, x.fractionX());
        assertEquals(0, x.fractionY());

        SubpixelPositioning vertical = new SubpixelPositioning(1, steps);
        GlyphPosition.Quantized y = vertical.resolve(5.25, value);
        assertEquals(new GlyphPosition.Quantized(vertical, 5, whole, 0, index), y);
        assertEquals(0, y.fractionX());
        assertEquals((double) index / steps, y.fractionY());
    }

    @Test
    void distinguishesValuesThatMultiplyToTheSameHalfStep() {
        SubpixelPositioning thirds = new SubpixelPositioning(3, 3);
        // These coordinates are just below 5/6 and -1/6. Multiplying by 3 rounds both products
        // to half-integers, which would incorrectly carry both positions into the next pixel.
        double x = Math.nextDown(5.0 / 6);
        double y = Math.nextDown(-1.0 / 6);
        assertEquals(2.5, x * 3);
        assertEquals(-0.5, y * 3);
        assertEquals(new GlyphPosition.Quantized(thirds, 0, -1, 2, 2), thirds.resolve(x, y));
        assertEquals(new GlyphPosition.Quantized(thirds, 1, 0, 0, 0), thirds.resolve(Math.nextUp(x), Math.nextUp(y)));
    }

    @Test
    void axesHaveIndependentResolutions() {
        SubpixelPositioning positioning = new SubpixelPositioning(8, 2);
        GlyphPosition.Quantized position = positioning.resolve(10.4, -3.4);
        assertEquals(new GlyphPosition.Quantized(positioning, 10, -4, 3, 1), position);
        assertEquals(0.375, position.fractionX());
        assertEquals(0.5, position.fractionY());
    }

    @Test
    void allowedPositionsResolveToThemselves() {
        for (int steps = 1; steps <= MAX_STEPS; steps++) {
            SubpixelPositioning positioning = new SubpixelPositioning(steps, steps);
            for (int whole : new int[] { -MAX_DISTANCE, -1000, -1, 0, 1, 1000, MAX_DISTANCE - 1 }) {
                for (int index = 0; index < steps; index++) {
                    double value = whole + (double) index / steps;
                    var expected = new GlyphPosition.Quantized(positioning, whole, whole, index, index);
                    assertEquals(expected, positioning.resolve(value, value));
                    assertTrue(expected.fractionX() >= 0 && expected.fractionX() < 1);
                }
            }
        }
    }

    @Test
    void carriesUpToTheEndOfTheRange() {
        SubpixelPositioning positioning = new SubpixelPositioning(4, 1);
        assertEquals(new GlyphPosition.Quantized(positioning, MAX_DISTANCE, MAX_DISTANCE, 0, 0),
                positioning.resolve(MAX_DISTANCE - 0.1, MAX_DISTANCE - 0.5));
        assertEquals(new GlyphPosition.Quantized(positioning, MAX_DISTANCE, -MAX_DISTANCE, 0, 0),
                positioning.resolve(MAX_DISTANCE, -MAX_DISTANCE));
    }

    @ParameterizedTest
    @ValueSource(doubles = {
            MAX_DISTANCE + 0.1, -MAX_DISTANCE - 0.1,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejectsInvalidCoordinates(double value) {
        SubpixelPositioning positioning = new SubpixelPositioning(1, 1);
        assertThrows(IllegalArgumentException.class, () -> positioning.resolve(value, 0));
        assertThrows(IllegalArgumentException.class, () -> positioning.resolve(0, value));
    }

    @ParameterizedTest
    @ValueSource(ints = { Integer.MIN_VALUE, -1, 0, MAX_STEPS + 1, Integer.MAX_VALUE })
    void rejectsInvalidSteps(int steps) {
        assertThrows(IllegalArgumentException.class, () -> new SubpixelPositioning(steps, 1));
        assertThrows(IllegalArgumentException.class, () -> new SubpixelPositioning(1, steps));
    }
}

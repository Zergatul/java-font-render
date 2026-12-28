package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ColorImageTest {

    private static final int RED = 0xFFFF0000;
    private static final int BLUE = 0xFF0000FF;

    @ParameterizedTest
    @CsvSource({
            "00000000, FF123456, 255, FF123456",
            "00000000, FF123456, 128, 80123456", // the color is not multiplied by alpha
            "00000000, 80123456, 255, 80123456",
            "00000000, 80123456, 128, 40123456",
            "FF123456, 00FFFFFF, 255, FF123456",
            "FF123456, FFFFFFFF, 0, FF123456",
            "80123456, 00FFFFFF, 255, 80123456",
            "00FFFFFF, 00FFFFFF, 255, 00000000", // no color is left
            "FFFFFFFF, FF000000, 51, FFCCCCCC",
            "FF0000FF, 80FF0000, 255, FF80007F",
            "FFFF0000, 800000FF, 255, FF7F0080", // the order matters
            "80FF0000, 800000FF, 255, C05500AA", // two thirds of the result come from the upper one
    })
    void blendsOverThePixelBelow(String below, String color, int coverage, String expected) {
        int actual = ColorImage.over(argb(below), argb(color), coverage);
        assertEquals(expected, String.format("%08X", actual));
    }

    /** Compares with the definition of the operator, calculated without rounding in between. */
    @Test
    void roundsOnlyOnce() {
        Random random = new Random(19);
        BigDecimal max = BigDecimal.valueOf(255);
        for (int i = 0; i < 20_000; i++) {
            int below = random.nextInt();
            int color = random.nextInt();
            int coverage = random.nextInt(256);
            BigDecimal share = BigDecimal.valueOf((long) (color >>> 24) * coverage).divide(max.multiply(max),
                    MathContext.DECIMAL128);
            BigDecimal shareBelow = BigDecimal.valueOf(below >>> 24).divide(max, MathContext.DECIMAL128)
                    .multiply(BigDecimal.ONE.subtract(share));
            BigDecimal total = share.add(shareBelow);
            int expected = round(total.multiply(max));
            for (int shift = 16; expected != 0 && shift >= 0; shift -= 8) {
                BigDecimal sum = share.multiply(BigDecimal.valueOf(color >> shift & 0xFF))
                        .add(shareBelow.multiply(BigDecimal.valueOf(below >> shift & 0xFF)));
                expected = expected << 8 | round(sum.divide(total, MathContext.DECIMAL128));
            }
            assertEquals(expected, ColorImage.over(below, color, coverage),
                    () -> String.format("%08X over %08X, coverage %d", color, below, coverage));
        }
    }

    private static int round(BigDecimal value) {
        // Exact ties would otherwise depend on the last digit.
        return value.round(new MathContext(30)).setScale(0, RoundingMode.HALF_UP).intValueExact();
    }

    @Test
    void drawsAtThePlaceOfTheMask() {
        ColorImage image = new ColorImage(-2, 5, 4, 3);
        image.draw(mask(-1, 6, 2, 1, 255, 0), RED);
        for (int y = 4; y <= 8; y++) {
            for (int x = -3; x <= 2; x++) {
                assertEquals(x == -1 && y == 6 ? RED : 0, image.colorAt(x, y), x + ", " + y);
            }
        }
        assertEquals(RED, image.pixels()[5]);
        assertEquals(0, image.colorAt(Integer.MIN_VALUE, Integer.MAX_VALUE));
        image.fill(BLUE);
        assertEquals(BLUE, image.colorAt(1, 7));
        assertEquals(0, image.colorAt(2, 7));
    }

    @Test
    void clipsMasks() {
        ColorImage image = new ColorImage(10, 20, 2, 2);
        image.draw(mask(9, 19, 4, 4, // covers the image with a margin of one pixel
                0, 1, 2, 3,
                4, 51, 102, 7,
                8, 153, 204, 11,
                12, 13, 14, 15), 0xFF000000);
        assertArrayEquals(new int[] { 51 << 24, 102 << 24, 153 << 24, 204 << 24 }, image.pixels());

        for (int[] outside : new int[][] {
                { 8, 20 }, { 12, 20 }, { 10, 18 }, { 10, 22 },
                { Integer.MIN_VALUE, 20 }, { Integer.MAX_VALUE - 2, Integer.MIN_VALUE } }) {
            ColorImage untouched = new ColorImage(10, 20, 2, 2);
            untouched.draw(mask(outside[0], outside[1], 2, 2, 255, 255, 255, 255), RED);
            assertArrayEquals(new int[4], untouched.pixels());
        }
        image.draw(new PlacedMask(10, 20, CoverageMask.EMPTY), RED);
        new ColorImage(0, 0, 0, 0).draw(mask(0, 0, 1, 1, 255), RED);
    }

    @Test
    void coversWholePixels() {
        ColorImage image = ColorImage.covering(new PixelBounds(-1.25, 2, 3, 4.01));
        assertArrayEquals(new int[] { -2, 2, 5, 3 },
                new int[] { image.left(), image.top(), image.width(), image.height() });
        assertEquals(0, ColorImage.covering(new PixelBounds(1, 1, 1, 5)).pixels().length);
    }

    @Test
    void rejectsUnsupportedSizes() {
        assertThrows(IllegalArgumentException.class, () -> new ColorImage(0, 0, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ColorImage(0, 0, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new ColorImage(0, 0, 1 << 13, (1 << 13) + 1));
        assertThrows(IllegalArgumentException.class, () -> new ColorImage(0, 0, 1 << 16, 1 << 16)); // 0 in an int
        assertThrows(IllegalArgumentException.class, () -> new ColorImage(Integer.MAX_VALUE, 0, 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> ColorImage.covering(new PixelBounds(-1e300, 0, 1e300, 1)));
        assertThrows(IllegalArgumentException.class, () -> ColorImage.covering(new PixelBounds(1e10, 0, 1e10, 1)));
    }

    private static PlacedMask mask(int left, int top, int width, int height, int... coverage) {
        byte[] bytes = new byte[coverage.length];
        for (int i = 0; i < coverage.length; i++) {
            bytes[i] = (byte) coverage[i];
        }
        return new PlacedMask(left, top, new CoverageMask(0, 0, width, height, bytes));
    }

    private static int argb(String text) {
        return Integer.parseUnsignedInt(text, 16);
    }
}

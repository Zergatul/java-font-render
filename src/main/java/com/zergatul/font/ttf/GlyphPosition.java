package com.zergatul.font.ttf;

/**
 * Position of a glyph origin on the canvas, split into a whole pixel and a fraction for each axis. The y-axis points
 * down.
 *
 * <p>The whole part is rounded down, also for negative coordinates, so the fractions are always at least 0 and less
 * than 1. Only the fractions affect the mask, while the whole part is applied by {@link #place}.
 */
sealed interface GlyphPosition {

    /** Returns the column of the pixel that contains the glyph origin. */
    int x();

    /** Returns the row of the pixel that contains the baseline. */
    int baselineY();

    double fractionX();

    double fractionY();

    /** Puts a mask rendered with the fractions of this position on the canvas. The mask is not copied. */
    default PlacedMask place(CoverageMask mask) {
        return new PlacedMask(x() + mask.left(), baselineY() + mask.top(), mask);
    }

    /**
     * Converts bounds in font units to the canvas, without rounding them to pixels.
     *
     * @param scale pixels per font unit
     * @throws IllegalArgumentException if the scaled bounds overflow
     */
    default PixelBounds place(OutlineBounds bounds, double scale) {
        return new PixelBounds(
                x() + (fractionX() + scale * bounds.xMin()), baselineY() + (fractionY() - scale * bounds.yMax()),
                x() + (fractionX() + scale * bounds.xMax()), baselineY() + (fractionY() - scale * bounds.yMin()));
    }

    /** Position with arbitrary fractions. */
    record Unrestricted(int x, int baselineY, double fractionX, double fractionY) implements GlyphPosition {}

    /**
     * Position with fractions that are multiples of a step. The indices count steps from the left side and the top of
     * the pixel. They are only comparable for equal positioning. For a given outline, scale and rasterizer,
     * positioning and indices identify the mask.
     */
    record Quantized(SubpixelPositioning positioning, int x, int baselineY, int indexX, int indexY)
            implements GlyphPosition {

        @Override
        public double fractionX() {
            return (double) indexX / positioning.stepsX();
        }

        @Override
        public double fractionY() {
            return (double) indexY / positioning.stepsY();
        }
    }

    /**
     * Splits a position without restricting its fractions. The only change is that a negative coordinate too close to
     * a whole one for {@code double} to represent the fraction is moved to it.
     *
     * @throws IllegalArgumentException if a coordinate is more than {@link Rasterizer#MAX_DISTANCE} away from 0
     */
    static Unrestricted unrestricted(double x, double baselineY) {
        checkRange(x, baselineY);
        int wholeX = wholePart(x);
        int wholeY = wholePart(baselineY);
        // The maximum discards the fractions of coordinates moved up, and turns -0.0 into 0.0.
        return new Unrestricted(wholeX, wholeY, Math.max(x - wholeX, 0.0), Math.max(baselineY - wholeY, 0.0));
    }

    static void checkRange(double x, double baselineY) {
        if (!(Math.abs(x) <= Rasterizer.MAX_DISTANCE && Math.abs(baselineY) <= Rasterizer.MAX_DISTANCE)) {
            throw new IllegalArgumentException("Glyph origin is out of range: " + x + ", " + baselineY);
        }
    }

    private static int wholePart(double value) {
        int whole = (int) Math.floor(value);
        // Just below a whole coordinate, the fraction can round to 1.
        return value - whole < 1 ? whole : whole + 1;
    }
}

package com.zergatul.font.ttf;

/**
 * Restricts glyph origins to evenly spaced positions within a pixel, so that a glyph needs only a limited number of
 * different masks. For example, 4 by 1 steps allow quarters of a pixel horizontally and whole pixels vertically.
 *
 * <p>Each glyph should be resolved from its original position. Continuing from a resolved position would accumulate
 * the rounding errors along the line.
 *
 * @param stepsX number of horizontal positions per pixel
 * @param stepsY number of vertical positions per pixel
 */
record SubpixelPositioning(int stepsX, int stepsY) implements GlyphPositioning {

    static final int MAX_STEPS = 64;

    SubpixelPositioning {
        if (stepsX < 1 || stepsX > MAX_STEPS || stepsY < 1 || stepsY > MAX_STEPS) {
            throw new IllegalArgumentException("Steps per pixel must be between 1 and " + MAX_STEPS
                    + ": " + stepsX + "x" + stepsY);
        }
    }

    /**
     * Rounds each coordinate to the nearest allowed position, which can be in the next pixel. Halves are rounded
     * toward positive infinity, meaning to the right and down, also for negative coordinates.
     *
     * @param x         horizontal position of the glyph origin on the canvas in pixels
     * @param baselineY vertical position of the baseline on the canvas in pixels, pointing down
     * @throws IllegalArgumentException if a coordinate is more than {@link Rasterizer#MAX_DISTANCE} away from 0
     */
    @Override
    public GlyphPosition.Quantized resolve(double x, double baselineY) {
        GlyphPosition.checkRange(x, baselineY);
        long roundedX = nearestStep(x, stepsX);
        long roundedY = nearestStep(baselineY, stepsY);
        return new GlyphPosition.Quantized(
                this,
                (int) Math.floorDiv(roundedX, stepsX), (int) Math.floorDiv(roundedY, stepsY),
                Math.floorMod(roundedX, stepsX), Math.floorMod(roundedY, stepsY));
    }

    private static long nearestStep(double value, int steps) {
        double scaled = value * steps;
        long rounded = Math.round(scaled);
        // Multiplication can round a value just below a half step up to an apparent tie.
        // The fused operation recovers the sign of the error without rounding the product first.
        if (scaled == rounded - 0.5 && Math.fma(value, steps, -scaled) < 0) {
            return rounded - 1;
        }
        return rounded;
    }
}
